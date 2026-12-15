import React, { useState, useEffect, useRef } from "react";
import { useForm } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import { z } from "zod";
import { useMutation } from "@tanstack/react-query";
import { useNavigate } from "@tanstack/react-router";
import axios from "axios";
import { toast } from "sonner";
import { motion } from "framer-motion";
import { Shield, ArrowsClockwise } from "@phosphor-icons/react";

import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import {
  Form,
  FormControl,
  FormField,
  FormItem,
  FormMessage,
} from "@/components/ui/form";

import {
  LOGIN_USING_USERNAME,
  LOGIN_BY_USERNAME_TRUSTED,
} from "@/constants/urls";
import {
  setTokenInStorage,
  getTokenDecodedData,
} from "@/lib/auth/sessionUtility";
import { TokenKey } from "@/constants/auth/tokens";
import { fetchAndStoreInstituteDetails } from "@/services/fetchAndStoreInstituteDetails";
import { fetchAndStoreStudentDetails } from "@/services/studentDetails";
import { getStudentDisplaySettings } from "@/services/student-display-settings";
import { identifyUser } from "@/lib/analytics";
import { RefusedLinkSignIn } from "./RefusedLinkSignIn";
import { useTranslation } from "react-i18next";
import { getTerminology } from "@/components/common/layout-container/sidebar/utils";
import { ContentTerms, SystemTerms } from "@/types/naming-settings";

// Schemas for form validation
const usernameSchema = z.object({
  username: z.string().min(1, "Username is required"),
});

type UsernameFormValues = z.infer<typeof usernameSchema>;

/**
 * The institute to continue with after login.
 *
 * Prefers the one the caller already knows (domain routing resolved it). When it
 * could not — a shared domain has no institute_domain_routing row — fall back to
 * the access token, whose `authorities` map is keyed by institute id. Without this
 * the learner authenticates successfully and then stalls, because every follow-up
 * fetch is gated on having an institute.
 */
const resolveInstituteId = (
  known: string | undefined,
  tokenData: { authorities?: Record<string, unknown> } | null | undefined
): string | undefined => {
  if (known) return known;
  return Object.keys(tokenData?.authorities ?? {})[0];
};

/** The link does not sign anyone in by itself: refused, or no such username. */
const isRefused = (error: unknown) =>
  axios.isAxiosError(error) && [401, 404].includes(error.response?.status ?? 0);

interface SessionLoginFormProps {
  username: string;
  /**
   * Optional. Institutes served from a shared domain have no domain-routing row,
   * so the caller genuinely cannot resolve one. The username is globally unique,
   * so lookup works without it and the institute is read back off the JWT after
   * login (see resolveInstituteId).
   */
  instituteId?: string;
  onLoginSuccess: () => void;
  /**
   * Post-login navigation override. Default keeps the original behavior
   * (re-navigate to the live-class username route). Pages that host this form
   * elsewhere (e.g. the public subscription-manage route) pass their own
   * handler — usually a no-op, since onLoginSuccess re-renders them in place.
   */
  onNavigate?: () => void;
  /** Success-toast subtitle; defaults to the live-session wording. */
  successToastDescription?: string;
  /**
   * Which passwordless landing route hosts the form (GO, LIVE_CLASS, SUBSCRIPTIONS,
   * SUB_ORG_LEARNERS, PROFILE_EDIT). Sent with the trusted login so an institute that
   * requires login codes can let chosen routes keep working from the username alone.
   */
  linkRoute?: LoginLinkRoute;
}

export type LoginLinkRoute = "GO" | "LIVE_CLASS" | "SUBSCRIPTIONS" | "SUB_ORG_LEARNERS" | "PROFILE_EDIT";

export const SessionLoginForm: React.FC<SessionLoginFormProps> = ({
  username: urlUsername,
  instituteId,
  onLoginSuccess,
  onNavigate,
  successToastDescription,
  linkRoute = "LIVE_CLASS",
}) => {
  const { t } = useTranslation("study");
  const liveSession = getTerminology(ContentTerms.LiveSession, SystemTerms.LiveSession);
  const resolvedSuccessToastDescription =
    successToastDescription ?? t("liveClass.loginForm.toast.welcome", { liveSession: liveSession.toLowerCase() });
  const [refusedUsername, setRefusedUsername] = useState<string | null>(null);
  const navigate = useNavigate();
  const hasCalledInitialAPI = useRef(false);

  // Username form
  const usernameForm = useForm<UsernameFormValues>({
    resolver: zodResolver(usernameSchema),
    defaultValues: {
      username: urlUsername || "",
    },
  });

  /** Stores the session, then hands over to the page the link was for. */
  const finishLogin = async (tokens: { accessToken: string; refreshToken: string }) => {
    await setTokenInStorage(TokenKey.accessToken, tokens.accessToken);
    await setTokenInStorage(TokenKey.refreshToken, tokens.refreshToken);

    const tokenData = getTokenDecodedData(tokens.accessToken);
    const userId = tokenData?.user;
    const resolvedInstituteId = resolveInstituteId(instituteId, tokenData);
    if (!resolvedInstituteId || !userId) return;

    identifyUser(userId, {
      username: tokenData?.username,
      email: tokenData?.email,
    });

    try {
      await fetchAndStoreInstituteDetails(resolvedInstituteId, userId);
      getStudentDisplaySettings(true);
    } catch (error) {
      console.error("Error fetching institute details:", error);
    }

    try {
      await fetchAndStoreStudentDetails(resolvedInstituteId, userId);
    } catch {
      toast.error(t("liveClass.loginForm.toast.studentDetailsFailed"));
    }

    toast.success(t("liveClass.loginForm.toast.loginSuccessTitle"), {
      description: resolvedSuccessToastDescription,
    });

    if (onNavigate) {
      onNavigate();
    } else {
      navigate({
        to: "/study-library/live-class/$username",
        params: { username: urlUsername },
      });
    }

    onLoginSuccess();
  };

  // Looks the username up, then signs the learner in. Nothing but the username is read from
  // the answer: the server may send back what it was asked, whether or not it exists.
  const getUserDetailsMutation = useMutation({
    mutationFn: async (username: string) => {
      const response = await axios({
        method: "GET",
        url: LOGIN_USING_USERNAME,
        params: {
          username,
          portal: "LEARNER",
          // Omitted entirely when unknown — the endpoint treats it as optional
          // and matches on username + portal role instead.
          ...(instituteId ? { instituteId } : {}),
        },
      });
      return response.data;
    },
    onSuccess: async (data: { username?: string }, typedUsername) => {
      const learnerUsername = data.username || typedUsername;
      try {
        toast.info(t("liveClass.loginForm.toast.loggingIn"));
        const response = await axios.post(LOGIN_BY_USERNAME_TRUSTED, {
          username: learnerUsername,
          institute_id: instituteId,
          route: linkRoute,
        });

        if (response.data.accessToken) {
          await finishLogin(response.data);
        }
      } catch (error) {
        console.error("Trusted login failed:", error);
        // 401 = the institute requires a login code (?lc=) and this link has
        // none, or its code expired. The root route already tried any code.
        // Asking again cannot help, so offer a one-time code instead. 404 = no
        // such username; the same screen, so the page does not tell them apart.
        if (isRefused(error)) {
          setRefusedUsername(learnerUsername);
          return;
        }
        toast.error(t("liveClass.loginForm.toast.loginFailedLater"), {
          description: t("liveClass.loginForm.toast.emailServiceUnavailable"),
        });
      }
    },
    onError: (error: unknown, typedUsername) => {
      console.error("User lookup error:", error);
      if (isRefused(error)) {
        setRefusedUsername(typedUsername);
        return;
      }
      let errorMessage = t("liveClass.loginForm.toast.userNotFound");
      if (error && typeof error === "object" && "response" in error) {
        const responseError = error as {
          response?: { data?: { message?: string; ex?: string } };
        };
        errorMessage =
          responseError.response?.data?.message ||
          responseError.response?.data?.ex ||
          t("liveClass.loginForm.toast.userNotFound");
      }
      toast.error(t("liveClass.loginForm.toast.userLookupFailed"), {
        description: errorMessage,
      });
    },
  });

  // Automatically call the API when component mounts with urlUsername
  useEffect(() => {
    if (
      urlUsername &&
      urlUsername.trim() !== "" &&
      !hasCalledInitialAPI.current
    ) {
      hasCalledInitialAPI.current = true;
      getUserDetailsMutation.mutate(urlUsername);
    }
  }, [urlUsername]); // eslint-disable-line react-hooks/exhaustive-deps

  const onUsernameSubmit = (values: UsernameFormValues) => {
    getUserDetailsMutation.mutate(values.username);
  };

  if (refusedUsername) {
    return (
      <RefusedLinkSignIn
        username={refusedUsername}
        instituteId={instituteId}
        onSignedIn={finishLogin}
      />
    );
  }

  return (
    <div className="w-full max-w-md mx-auto space-y-6">
      <div className="text-center space-y-2">
        <h2 className="text-2xl font-semibold text-gray-900">
          {t("liveClass.loginForm.heading")}
        </h2>
        <p className="text-sm text-gray-600">
          {getUserDetailsMutation.isPending
            ? t("liveClass.loginForm.loadingUserDetails")
            : t("liveClass.loginForm.subtitle", { liveSession: liveSession.toLowerCase() })}
        </p>
      </div>

      {/* Show info when email service is disabled - using direct login */}
      <motion.div
        initial={{ opacity: 0, y: -10 }}
        animate={{ opacity: 1, y: 0 }}
        className="p-4 bg-blue-50 border border-blue-200 rounded-lg"
      >
        <div className="flex items-start gap-3">
          <Shield className="w-5 h-5 text-blue-600 flex-shrink-0 mt-0.5" />
          <div>
            <h4 className="font-medium text-blue-800 text-sm">
              {t("liveClass.loginForm.quickLoginTitle")}
            </h4>
            <p className="text-blue-700 text-sm mt-1">
              {t("liveClass.loginForm.quickLoginDescription")}
            </p>
          </div>
        </div>
      </motion.div>

      {getUserDetailsMutation.isPending ? (
        <motion.div
          initial={{ opacity: 0, y: 20 }}
          animate={{ opacity: 1, y: 0 }}
          transition={{ duration: 0.3 }}
          className="flex flex-col items-center space-y-4"
        >
          <ArrowsClockwise className="w-8 h-8 animate-spin text-gray-600" />
          <p className="text-sm text-gray-600">{t("liveClass.loginForm.findingUserDetails")}</p>
        </motion.div>
      ) : (
        <motion.div
          initial={{ opacity: 0, y: 20 }}
          animate={{ opacity: 1, y: 0 }}
          transition={{ duration: 0.3 }}
        >
          <Form {...usernameForm}>
            <form
              onSubmit={usernameForm.handleSubmit(onUsernameSubmit)}
              className="space-y-4"
            >
              <FormField
                control={usernameForm.control}
                name="username"
                render={({ field }) => (
                  <FormItem>
                    <Label htmlFor="username">{t("liveClass.loginForm.usernameLabel")}</Label>
                    <FormControl>
                      <div className="relative">
                        <Input
                          {...field}
                          id="username"
                          type="text"
                          placeholder={t("liveClass.loginForm.usernamePlaceholder")}
                          className="h-11 pe-10"
                          disabled={getUserDetailsMutation.isPending}
                        />
                        <Shield className="absolute end-3 top-3 w-4 h-4 text-gray-400" />
                      </div>
                    </FormControl>
                    <FormMessage />
                  </FormItem>
                )}
              />

              <Button
                type="submit"
                className="w-full h-11"
                disabled={getUserDetailsMutation.isPending}
              >
                {getUserDetailsMutation.isPending ? (
                  <div className="flex items-center space-x-2">
                    <ArrowsClockwise className="w-4 h-4 animate-spin" />
                    <span>{t("liveClass.loginForm.findingUser")}</span>
                  </div>
                ) : (
                  <div className="flex items-center space-x-2">
                    <Shield className="w-4 h-4" />
                    <span>{t("liveClass.loginForm.continue")}</span>
                  </div>
                )}
              </Button>
            </form>
          </Form>
        </motion.div>
      )}
    </div>
  );
};
