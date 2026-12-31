import React, { useState, useRef, useEffect, useMemo } from "react";
import { z } from "zod";
import { useForm } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import { useMutation } from "@tanstack/react-query";
import { toast } from "sonner";
import { useNavigate, useRouterState } from "@tanstack/react-router";
import axios, { AxiosError } from "axios";
import { useTranslation } from "react-i18next";

interface ErrorResponse {
    message?: string;
    ex?: string;
    responseCode?: string;
    url?: string;
    date?: string;
}
import { Form, FormControl, FormField, FormItem } from "@/components/ui/form";
import { Input } from "@/components/ui/input";
import { MyButton } from '@/components/design-system/button';
import { CodeBoxes, codeBox, OtherWays, QuietLink, Working } from '../ui/sign-in-parts';
import PhoneInput from "react-phone-input-2";
import "react-phone-input-2/lib/bootstrap.css";

import { useQueryClient } from '@tanstack/react-query';
import { handleLoginFlow, navigateFromLoginFlow } from '@/lib/auth/loginFlowHandler';
import { trackEvent } from '@/lib/amplitude';
import { getCachedInstituteBranding, getPreferredPhoneCountries } from '@/services/domain-routing';
import { REQUEST_WHATSAPP_OTP, VERIFY_WHATSAPP_OTP_LOGIN } from "@/constants/urls";
import { phoneSchema as phoneValidationSchema } from "@/lib/phone-validation";

const phoneSchema = z.object({
    phone: phoneValidationSchema({ required: true, label: 'WhatsApp number' }),
});

const otpSchema = z.object({
    otp: z
        .array(z.string())
        .length(6)
        .transform((val) => val.join("")),
});

// Server messages are shown as-is only when they read like a sentence. A nested
// service dump ("510 : {"url":...}") or a stack trace means nothing to the person
// logging in, so it falls back to the friendly translated text.
const readableServerMessage = (message: string | undefined, fallback: string) => {
    if (!message) return fallback;
    const looksTechnical =
        /^\d{3}\s*:/.test(message) ||
        message.includes("{") ||
        /https?:\/\//.test(message) ||
        /exception/i.test(message);
    return looksTechnical ? fallback : message;
};

type PhoneFormValues = z.infer<typeof phoneSchema>;
type OtpFormValues = { otp: string[] };

export function PhoneLoginForm({
    onSwitchToUsername,
    onSwitchToEmail,
    type,
    courseId,
    onSwitchToSignup,
    allowUsernamePasswordAuth,
    allowEmailOtpAuth,
    allowSignup = false,
}: {
    onSwitchToUsername?: () => void;
    onSwitchToEmail?: () => void;
    type?: string;
    courseId?: string;
    onSwitchToSignup?: () => void;
    allowUsernamePasswordAuth?: boolean;
    allowEmailOtpAuth?: boolean;
    allowSignup?: boolean;
}) {
    const { t } = useTranslation("loginPhoneLoginForm");
    const [isOtpSent, setIsOtpSent] = useState(false);
    const { defaultCountry, preferredCountries } = useMemo(
        () => getPreferredPhoneCountries(),
        [],
    );
    const [phoneDial, setPhoneDial] = useState("");
    const [timer, setTimer] = useState(0);
    const timerRef = useRef<NodeJS.Timeout | null>(null);
    const navigate = useNavigate();
    const otpInputRefs = useRef<(HTMLInputElement | null)[]>([]);
    const [isLoading, setIsLoading] = useState(false);
    const queryClient = useQueryClient();
    const domainRouting = getCachedInstituteBranding() || { instituteId: "" };

    const redirect = useRouterState({
        select: (s) =>
            (s.location.search as Record<string, unknown>).redirect ?? "/login/",
    });

    const phoneForm = useForm<PhoneFormValues>({
        resolver: zodResolver(phoneSchema),
        defaultValues: {
            phone: "",
        },
    });
    const startTimer = () => {
        setTimer(60);
        if (timerRef.current) clearInterval(timerRef.current);

        timerRef.current = setInterval(() => {
            setTimer((prev) => {
                if (prev <= 1) {
                    clearInterval(timerRef.current!);
                    return 0;
                }
                return prev - 1;
            });
        }, 1000);
    };
    useEffect(() => {
        return () => {
            if (timerRef.current) clearInterval(timerRef.current);
        };
    }, []);

    const otpForm = useForm<OtpFormValues>({
        resolver: zodResolver(otpSchema),
        defaultValues: {
            otp: Array(6).fill(""),
        },
    });

    const sendOtpMutation = useMutation({
        mutationFn: ({
            phone,
            instituteId,
        }: {
            phone: string;
            instituteId: string;
        }) => axios.post(REQUEST_WHATSAPP_OTP, { phone_number: phone, institute_id: instituteId }),
        onMutate: () => {
            setIsLoading(true);
        },
        onSuccess: () => {
            setIsLoading(false);
            setIsOtpSent(true);
            startTimer();
            toast.success(t("toast.otpSent"));
        },
        onError: (error: AxiosError<ErrorResponse>) => {
            setIsLoading(false);
            const errorData = error.response?.data;
            if (
                errorData?.ex === "User not found!" ||
                errorData?.responseCode === "User not found!"
            ) {
                toast.error(t("toast.accountNotFound"), {
                    duration: 5000,
                });
                setTimeout(() => {
                    if (onSwitchToSignup) {
                        onSwitchToSignup();
                    }
                }, 2000);
            } else if (errorData?.ex || errorData?.responseCode) {
                toast.error(
                    readableServerMessage(
                        errorData.ex || errorData.responseCode,
                        t("toast.sendOtpFailedGeneric"),
                    ),
                );
            } else {
                toast.error(t("toast.sendOtpFailedGeneric"));
            }
        },
    });

    const verifyOtpMutation = useMutation({
        mutationFn: (data: { phone: string; otp: string }) =>
            axios.post(VERIFY_WHATSAPP_OTP_LOGIN, { phone_number: data.phone, otp: data.otp, institute_id: domainRouting.instituteId }),
        onSuccess: async (response) => {
            try {
                if (!response.data || !response.data.accessToken) {
                    toast.error(t("toast.loginMissingCredentials"));
                    return;
                }

                trackEvent('Login Success', {
                    login_method: 'phone_otp',
                    timestamp: new Date().toISOString(),
                });

                const result = await handleLoginFlow({
                    loginMethod: 'phone_otp',
                    accessToken: response.data.accessToken,
                    refreshToken: response.data.refreshToken,
                    queryClient,
                });

                if (result.shouldShowInstituteSelection) {
                    window.location.href = '/login?showInstituteSelection=true';
                } else {
                    navigateFromLoginFlow(result);
                }
            } catch {
                toast.error(t("toast.loginProcessingError"));
            }
        },
        onError: (error: AxiosError<ErrorResponse>) => {
            const errorData = error.response?.data;
            if (errorData?.ex || errorData?.responseCode) {
                toast.error(
                    readableServerMessage(
                        errorData.ex || errorData.responseCode,
                        t("toast.invalidOtpFallback"),
                    ), {
                    duration: 5000,
                    description: t("toast.invalidOtpDescription"),
                });
            } else {
                toast.error(t("toast.invalidOtpFallback"), {
                    description: t("toast.invalidOtpGenericDescription"),
                    duration: 5000,
                });
            }
            otpForm.reset();
        },
        onSettled: () => {
            setIsLoading(false);
        },
    });

    // A code signs in once, so a double tap must not send it twice.
    const verifying = useRef(false);
    const verifyOnce = (data: { phone: string; otp: string }) => {
        if (verifying.current) return;
        verifying.current = true;
        setIsLoading(true);
        verifyOtpMutation.mutate(data, {
            onSettled: () => {
                verifying.current = false;
                setIsLoading(false);
            },
        });
    };

    const onPhoneSubmit = (data: PhoneFormValues) => {
        // Clean numeric phone for DB query (phone is validated as required by the
        // form schema, but the type is optional — guard so the build type-checks).
        const cleanedPhone = (data.phone ?? "").replace(/\D/g, "");
        setPhoneDial(cleanedPhone);
        const instituteId = domainRouting.instituteId || "";
        sendOtpMutation.mutate({ phone: cleanedPhone, instituteId });
    };

    const onOtpSubmit = () => {
        const otpArray = otpForm.getValues().otp;
        if (otpArray.every((val) => val !== "")) {
            verifyOnce({
                phone: phoneDial,
                otp: otpArray.join(""),
            });
        } else {
            setIsLoading(false);
            toast.error(t("toast.fillAllOtpFields"));
        }
    };

    const handleOtpPaste = (e: React.ClipboardEvent<HTMLInputElement>) => {
        e.preventDefault();

        const pastedData = e.clipboardData.getData("text");
        const digits = pastedData.replace(/[^0-9]/g, "").split("");
        const validDigits = digits.slice(0, 6);

        if (validDigits.length > 0) {
            const newOtp = Array(6).fill("");

            validDigits.forEach((digit, index) => {
                newOtp[index] = digit;
            });

            otpForm.setValue("otp", newOtp);

            const nextEmptyIndex = validDigits.length < 6 ? validDigits.length : 5;
            otpInputRefs.current[nextEmptyIndex]?.focus();
        }
    };

    const handleBackToPhone = () => {
        setIsOtpSent(false);
        setTimer(0);
        otpForm.reset();
    };

    const handleOtpChange = (element: HTMLInputElement, index: number) => {
        const value = element.value;
        if (value) {
            const newOtp = [...otpForm.getValues().otp];
            newOtp[index] = value.substring(0, 1);
            otpForm.setValue("otp", newOtp);

            if (index < 5 && value.length === 1) {
                otpInputRefs.current[index + 1]?.focus();
            }
        }
    };

    const handleOtpKeyDown = (
        e: React.KeyboardEvent<HTMLInputElement>,
        index: number
    ) => {
        const currentValue = otpForm.getValues().otp[index];

        if (e.key === "Backspace") {
            if (!currentValue && index > 0) {
                const newOtp = [...otpForm.getValues().otp];
                newOtp[index - 1] = "";
                otpForm.setValue("otp", newOtp);
                otpInputRefs.current[index - 1]?.focus();
            } else if (currentValue) {
                const newOtp = [...otpForm.getValues().otp];
                newOtp[index] = "";
                otpForm.setValue("otp", newOtp);
            }
        }
    };

    return (
        <div className="flex w-full flex-col gap-4">
            {!isOtpSent ? (
                <Form {...phoneForm}>
                    <form
                        onSubmit={phoneForm.handleSubmit(onPhoneSubmit)}
                        className="flex w-full flex-col gap-4"
                    >
                        <FormField
                            control={phoneForm.control}
                            name="phone"
                            render={({ field }) => (
                                <FormItem>
                                    <FormControl>
                                        <div className="relative">
                                            <label className="mb-2 block text-body font-medium leading-none text-neutral-800">
                                                {t('whatsappLabel')}
                                            </label>
                                            <PhoneInput
                                                country={defaultCountry}
                                                preferredCountries={preferredCountries}
                                                value={field.value}
                                                onChange={(value) => field.onChange(value)}
                                                inputClass={`!h-10 ${phoneForm.formState.errors.phone ? '!border-danger-500' : ''}`}
                                            />
                                            {phoneForm.formState.errors.phone && (
                                                <p className="mt-1 text-caption text-danger-600">
                                                    {phoneForm.formState.errors.phone.message}
                                                </p>
                                            )}
                                        </div>
                                    </FormControl>
                                </FormItem>
                            )}
                        />
                        <MyButton
                            type="submit"
                            scale="large"
                            disabled={isLoading}
                            className="h-10 w-full"
                        >
                            {isLoading ? (
                                <Working>{t('sendingOtp')}</Working>
                            ) : (
                                t('sendOtpWhatsapp')
                            )}
                        </MyButton>
                    </form>
                </Form>
            ) : (
                <Form {...otpForm}>
                    <form
                        onSubmit={otpForm.handleSubmit(onOtpSubmit)}
                        className="flex w-full flex-col gap-4"
                    >
                        <div className="flex flex-col gap-1">
                            <h2 className="text-title text-neutral-900">{t('checkWhatsapp')}</h2>
                            <p className="text-body text-neutral-600">
                                {t('codeSentTo')}{' '}
                                <span className="whitespace-nowrap font-medium text-neutral-900">
                                    +{phoneDial}
                                </span>
                            </p>
                        </div>
                        <CodeBoxes>
                            {[0, 1, 2, 3, 4, 5].map((index) => (
                                <FormField
                                    key={index}
                                    control={otpForm.control}
                                    name={`otp.${index}`}
                                    render={({ field }) => (
                                        <FormItem>
                                            <FormControl>
                                                <Input
                                                    {...field}
                                                    ref={(el) => (otpInputRefs.current[index] = el)}
                                                    type="text"
                                                    inputMode="numeric"
                                                    maxLength={1}
                                                    className={codeBox}
                                                    onChange={(e) =>
                                                        handleOtpChange(e.target, index)
                                                    }
                                                    onKeyDown={(e) => handleOtpKeyDown(e, index)}
                                                    onPaste={(e) => handleOtpPaste(e)}
                                                />
                                            </FormControl>
                                        </FormItem>
                                    )}
                                />
                            ))}
                        </CodeBoxes>
                        <MyButton
                            type="submit"
                            scale="large"
                            disabled={
                                !otpForm.getValues().otp.every((value) => value !== '') || isLoading
                            }
                            className="h-10 w-full"
                        >
                            {isLoading ? <Working>{t('verifying')}</Working> : t('verifyAndSignIn')}
                        </MyButton>
                        <OtherWays>
                            <QuietLink onClick={handleBackToPhone}>
                                {t('backToPhoneEntry')}
                            </QuietLink>
                            <QuietLink
                                onClick={() =>
                                    timer === 0 &&
                                    sendOtpMutation.mutate({
                                        phone: phoneDial,
                                        instituteId: domainRouting.instituteId || '',
                                    })
                                }
                                disabled={timer > 0}
                            >
                                {timer > 0 ? t('resendIn', { count: timer }) : t('resendCode')}
                            </QuietLink>
                        </OtherWays>
                    </form>
                </Form>
            )}

            {(((allowEmailOtpAuth ?? true) && onSwitchToEmail) ||
                ((allowUsernamePasswordAuth ?? true) && onSwitchToUsername)) && (
                <OtherWays>
                    {(allowEmailOtpAuth ?? true) && onSwitchToEmail && (
                        <QuietLink onClick={onSwitchToEmail}>{t('useEmailOtp')}</QuietLink>
                    )}
                    {(allowUsernamePasswordAuth ?? true) && onSwitchToUsername && (
                        <QuietLink onClick={onSwitchToUsername}>
                            {t('useUsernamePassword')}
                        </QuietLink>
                    )}
                </OtherWays>
            )}

            {allowSignup && (
                <p className="text-center text-body text-neutral-600">
                    {t('noAccount')}{' '}
                    <QuietLink onClick={onSwitchToSignup || (() => navigate({ to: '/signup' }))}>
                        {t('signUpHere')}
                    </QuietLink>
                </p>
            )}
        </div>
    );
}
