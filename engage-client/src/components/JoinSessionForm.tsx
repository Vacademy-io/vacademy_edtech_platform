// src/components/JoinSessionForm.tsx
import React, { useEffect, useState } from 'react';
import { createPortal } from 'react-dom';
import { zodResolver } from "@hookform/resolvers/zod";
import type { ControllerRenderProps } from 'react-hook-form';
import { useForm } from "react-hook-form";
import * as z from "zod";
import { Button } from '@/components/ui/button';
import { Input } from '@/components/ui/input';
import { Card, CardContent, CardDescription, CardFooter, CardHeader, CardTitle } from '@/components/ui/card';
import { Form, FormControl, FormField, FormItem, FormLabel, FormMessage } from "@/components/ui/form";
import { Loader2, LogIn } from 'lucide-react';
import { USERNAME_MAX_LENGTH } from '@/services/engageApi';
import { GameAvatarView, GameThemeRoot, randomAvatarId, randomNickname } from '@/game-theme';
import '@/game-theme/game-theme.css';
import './joinTheme.css';
import { getLastBuiltInAvatar } from '@/lib/gameShow';
import { AvatarPickerSheet } from './game/AvatarPickerSheet';

// Names are trimmed before checking, so an all-spaces name is rejected here, not by the server
const formSchema = z.object({
  inviteCode: z.string().trim().min(4, "Invite code must be at least 4 characters").max(10, "Invite code too long"),
  username: z.string().trim()
    .min(2, "Your name must be at least 2 characters")
    .max(USERNAME_MAX_LENGTH, `Your name can be at most ${USERNAME_MAX_LENGTH} characters`),
});

type JoinFormValues = z.infer<typeof formSchema>;

/** The avatar shown on the form; chosen = the learner picked it here (otherwise a kept photo wins on rejoin). */
export interface JoinAvatarChoice {
  avatar: string;
  chosen: boolean;
}

interface JoinSessionFormProps {
  onJoin: (inviteCode: string, username: string, avatar: JoinAvatarChoice) => Promise<void>;
  isJoining: boolean;
  initialError?: string | null;
  initialInviteCode?: string;
  /** Game Show theme of the session behind the typed code (null = plain join page). */
  themeId?: string | null;
  /** Called with the code as it is typed, so the page can look up the session's theme. */
  onInviteCodeChange?: (inviteCode: string) => void;
}

export const JoinSessionForm: React.FC<JoinSessionFormProps> = ({ onJoin, isJoining, initialError, initialInviteCode, themeId, onInviteCodeChange }) => {
  const [error, setError] = useState<string | null>(initialError || null);
  // Avatar for Game Show sessions (sent on join in every mode; CLASSIC simply ignores it)
  const [avatar, setAvatar] = useState<string>(() => getLastBuiltInAvatar() ?? randomAvatarId());
  const [avatarChosen, setAvatarChosen] = useState(false);
  const [pickerOpen, setPickerOpen] = useState(false);

  const form = useForm<JoinFormValues>({
    resolver: zodResolver(formSchema),
    defaultValues: {
      inviteCode: (initialInviteCode || "").trim().toUpperCase(),
      username: "",
    },
  });

  const typedCode = form.watch('inviteCode');
  useEffect(() => {
    onInviteCodeChange?.((typedCode || '').trim().toUpperCase());
  }, [typedCode, onInviteCodeChange]);

  const handleSubmit = async (values: JoinFormValues) => {
    setError(null);
    try {
      await onJoin(values.inviteCode.trim().toUpperCase(), values.username.trim(), { avatar, chosen: avatarChosen });
    } catch (e: any) {
      setError(e.message || "Failed to join. Please check the code and try again.");
    }
  };

  return (
    <Card className="gs-join-card w-full max-w-md bg-black/40 backdrop-blur-xl border border-white/20 rounded-2xl shadow-2xl relative overflow-hidden">
      {/* Darker background for better text contrast */}
      <div className="gs-join-tint absolute inset-0 bg-gradient-to-r from-orange-900/30 to-orange-800/20 rounded-2xl pointer-events-none" />
      
      <CardHeader className="px-6 pt-8 pb-2 text-center relative z-10">
        <CardTitle className="gs-join-title text-xl font-semibold text-white">Join Live Session</CardTitle>
        <CardDescription className="gs-join-desc text-sm text-white/90 pt-1">Enter the invite code and your name to participate.</CardDescription>
      </CardHeader>
      <Form {...form}>
        <form onSubmit={form.handleSubmit(handleSubmit)}>
          <CardContent className="px-6 pt-5 space-y-5 pb-5 relative z-10">
            <FormField
              control={form.control}
              name="inviteCode"
              render={({ field }: { field: ControllerRenderProps<JoinFormValues, 'inviteCode'> }) => (
                <FormItem>
                  <FormLabel className="gs-join-label text-white font-medium">Invite Code</FormLabel>
                  <FormControl>
                    <Input
                      placeholder="e.g., A1B2C"
                      {...field}
                      className="gs-join-input bg-white/10 border border-white/20 text-white placeholder:text-white/50 h-10 tracking-wider uppercase focus:border-orange-400/50 focus:ring-orange-400/25 backdrop-blur-sm transition-all duration-300 ease-out hover:bg-white/15"
                      disabled={isJoining}
                      onChange={(e: React.ChangeEvent<HTMLInputElement>) => field.onChange(e.target.value.toUpperCase())}
                    />
                  </FormControl>
                  <FormMessage className="text-red-300" />
                </FormItem>
              )}
            />
            <div className="flex items-center gap-3">
              <GameAvatarView avatar={avatar} size="lg" title="Your avatar" />
              <div className="flex-1 min-w-0">
                <p className="gs-join-label text-white font-medium text-sm">Your avatar</p>
                <p className="gs-join-help text-xs text-white/60">{themeId ? 'Shown next to your name on the big screen.' : 'Shown next to your name in themed sessions.'}</p>
              </div>
              <button
                type="button"
                onClick={() => setPickerOpen(true)}
                disabled={isJoining}
                className="gs-join-avatar-btn gs-join-ghost px-4 rounded-xl bg-white/10 hover:bg-white/20 border border-white/20 text-white text-sm font-semibold transition-colors focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-orange-300 disabled:opacity-50"
                aria-label="Change your avatar"
              >
                Change
              </button>
            </div>
            <FormField
              control={form.control}
              name="username"
              render={({ field }: { field: ControllerRenderProps<JoinFormValues, 'username'> }) => (
                <FormItem>
                  <FormLabel className="gs-join-label text-white font-medium">Your Username</FormLabel>
                  <div className="flex items-center gap-2">
                    <FormControl>
                      <Input
                        placeholder="Enter your name or email"
                        maxLength={USERNAME_MAX_LENGTH}
                        {...field}
                        className="gs-join-input bg-white/10 border border-white/20 text-white placeholder:text-white/50 h-10 focus:border-orange-400/50 focus:ring-orange-400/25 backdrop-blur-sm transition-all duration-300 ease-out hover:bg-white/15"
                        disabled={isJoining}
                      />
                    </FormControl>
                    <button
                      type="button"
                      onClick={() => form.setValue('username', randomNickname(), { shouldValidate: true, shouldDirty: true })}
                      disabled={isJoining}
                      className="gs-join-ghost shrink-0 min-w-11 h-11 rounded-xl bg-white/10 hover:bg-white/20 border border-white/20 text-lg transition-colors focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-orange-300 disabled:opacity-50"
                      aria-label="Pick a random name"
                      title="Random name"
                    >
                      <span aria-hidden="true">🎲</span>
                    </button>
                  </div>
                  <FormMessage className="text-red-300" />
                  <p className="gs-join-help text-xs text-white/60 pt-1">
                    Use your email (up to {USERNAME_MAX_LENGTH} characters) to get the session action points, recording and presentation details. Other learners see only the part before the @.
                  </p>
                </FormItem>
              )}
            />
            {error && (
              <div className="bg-red-500/20 border border-red-400/30 rounded-lg px-3 py-2 backdrop-blur-sm">
                <p className="text-sm font-medium text-red-300 text-center">{error}</p>
              </div>
            )}
          </CardContent>
          <CardFooter className="px-6 pt-0 pb-6 relative z-10">
            <Button 
              type="submit" 
              className="gs-join-submit w-full h-10 rounded-xl bg-gradient-to-r from-green-600 to-emerald-700 hover:from-green-700 hover:to-emerald-800 text-white font-semibold backdrop-blur-sm transition-all duration-300 ease-out hover:scale-105 shadow-lg shadow-green-500/25 border-0" 
              disabled={isJoining}
            >
              {isJoining ? (
                <Loader2 className="mr-2 size-4 animate-spin" />
              ) : (
                <LogIn className="mr-2 size-4" />
              )}
              Join Session
            </Button>
          </CardFooter>
        </form>
      </Form>
      {pickerOpen && typeof document !== 'undefined'
        ? createPortal(
            <GameThemeRoot themeId={themeId || 'prime_time'} className="gs-portal-root">
              <AvatarPickerSheet
                current={avatar}
                allowUpload={false}
                uploadHint="You can add a photo after you join, if your host allows it."
                onClose={() => setPickerOpen(false)}
                onSaveBuiltIn={(id) => {
                  setAvatar(id);
                  setAvatarChosen(true);
                }}
              />
            </GameThemeRoot>,
            document.body
          )
        : null}
    </Card>
  );
};