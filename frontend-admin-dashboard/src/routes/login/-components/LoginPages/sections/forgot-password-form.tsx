'use client';

import { useEffect, useState } from 'react';
import { SignInFrame } from '../layout/sign-in-frame';
import { OrLine, OtherWays, QuietLink, quietLink, Working } from '../ui/sign-in-parts';
import { MyInput } from '@/components/design-system/input';
import { Link, useNavigate } from '@tanstack/react-router';
import { forgotPasswordSchema } from '@/schemas/login/login';
import { z } from 'zod';
import { forgotPassword } from '@/hooks/login/send-link-button';
import { useMutation } from '@tanstack/react-query';
import { MyButton } from '@/components/design-system/button';
import { toast } from 'sonner';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { Form, FormControl, FormField, FormItem } from '@/components/ui/form';
import { EnvelopeSimple, WhatsappLogo } from '@phosphor-icons/react';
import { goToMailSupport, goToWhatsappSupport } from '@/lib/utils';
import { useTranslation } from 'react-i18next';
import { uniformAuthAnswer } from '@/lib/auth/uniform-auth-answer';

type FormValues = z.infer<typeof forgotPasswordSchema>;

export function ForgotPassword() {
    const { t } = useTranslation('loginForgotPasswordForm');
    const navigate = useNavigate();
    const [cooldown, setCooldown] = useState(0);
    const [showSuccessModal, setShowSuccessModal] = useState(false);
    // auth_service's uniform answer (switch on), shown instead of "credentials sent".
    const [uniformNote, setUniformNote] = useState<string | null>(null);

    const form = useForm<FormValues>({
        resolver: zodResolver(forgotPasswordSchema),
        defaultValues: { email: '' },
        mode: 'onTouched',
    });

    useEffect(() => {
        let timer: NodeJS.Timeout | undefined;
        if (cooldown > 0) {
            timer = setInterval(() => {
                setCooldown((prev) => prev - 1);
            }, 1000);
        }
        return () => {
            if (timer) clearInterval(timer);
        };
    }, [cooldown]);

    const forgotPasswordMutation = useMutation({
        mutationFn: async (email: string) => {
            return await forgotPassword(email);
        },
        onSuccess: (response) => {
            if (response.status === 'success') {
                setUniformNote(uniformAuthAnswer(response.message));
                setCooldown(60);
                setShowSuccessModal(true);
                form.reset();
            } else {
                toast.error(t('accountNotFound'), {
                    description: response.message,
                    className: 'error-toast',
                    duration: 4000,
                });
            }
        },
        onError: (error: unknown) => {
            const errorMessage =
                error instanceof Error ? error.message : t('unableToProcessRequest');
            toast.error(t('somethingWentWrong'), {
                description: errorMessage,
                className: 'error-toast',
                duration: 3000,
            });
        },
    });

    const onSubmit = (values: FormValues) => {
        forgotPasswordMutation.mutate(values.email);
    };

    const isSending = forgotPasswordMutation.isPending;
    const cooldownActive = cooldown > 0;

    if (showSuccessModal) {
        return (
            <SignInFrame
                title={t('checkYourEmail')}
                subtitle={uniformNote ?? t('credentialsSentMessage')}
            >
                <div className="flex flex-col gap-3">
                    <MyButton
                        type="button"
                        scale="large"
                        className="h-10 w-full"
                        onClick={() => navigate({ to: '/login' })}
                    >
                        {t('backToLogin')}
                    </MyButton>
                    <OtherWays>
                        <QuietLink onClick={() => setShowSuccessModal(false)}>
                            {t('tryAgain')}
                        </QuietLink>
                    </OtherWays>
                </div>
            </SignInFrame>
        );
    }

    return (
        <SignInFrame title={t('forgotPasswordHeading')} subtitle={t('forgotPasswordSubHeading')}>
            <Form {...form}>
                <form onSubmit={form.handleSubmit(onSubmit)} className="flex w-full flex-col gap-4">
                    <FormField
                        control={form.control}
                        name="email"
                        render={({ field: { onChange, value, ...field } }) => (
                            <FormItem>
                                <FormControl>
                                    <MyInput
                                        inputType="email"
                                        inputPlaceholder="you@email.com"
                                        input={value}
                                        onChangeFunction={onChange}
                                        error={form.formState.errors.email?.message}
                                        required={true}
                                        size="large"
                                        label={t('emailLabel')}
                                        // Account identifier — keep browser fill.
                                        autoComplete="email"
                                        {...field}
                                        className="h-10 w-full"
                                    />
                                </FormControl>
                            </FormItem>
                        )}
                    />
                    <MyButton
                        type="submit"
                        scale="large"
                        className="h-10 w-full"
                        buttonType="primary"
                        layoutVariant="default"
                        disabled={isSending || cooldownActive}
                    >
                        {isSending ? (
                            <Working>{t('sending')}</Working>
                        ) : cooldownActive ? (
                            t('resendIn', { count: cooldown })
                        ) : (
                            t('sendResetLink')
                        )}
                    </MyButton>
                    <p className="text-center text-body text-neutral-600">
                        {t('rememberYourPassword')}{' '}
                        <Link to="/login" className={quietLink}>
                            {t('backToLogin')}
                        </Link>
                    </p>
                </form>
            </Form>

            <OrLine>{t('orConnectWithUs')}</OrLine>

            <div className="grid grid-cols-2 gap-3">
                <MyButton
                    buttonType="secondary"
                    type="button"
                    className="h-10 w-full"
                    onClick={goToWhatsappSupport}
                >
                    <WhatsappLogo className="size-4" />
                    WhatsApp
                </MyButton>
                <MyButton
                    buttonType="secondary"
                    type="button"
                    className="h-10 w-full"
                    onClick={goToMailSupport}
                >
                    <EnvelopeSimple className="size-4" />
                    {t('emailLabel')}
                </MyButton>
            </div>
        </SignInFrame>
    );
}
