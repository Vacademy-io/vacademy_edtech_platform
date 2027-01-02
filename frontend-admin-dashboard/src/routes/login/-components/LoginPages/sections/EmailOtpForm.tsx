import { hostProduct } from '@/lib/product-host';
import React, { useState, useRef, useEffect } from 'react';
import { z } from 'zod';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { useMutation, useQueryClient } from '@tanstack/react-query';
import { toast } from 'sonner';
import { useNavigate } from '@tanstack/react-router';
import axios from 'axios';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';
import { Form, FormControl, FormField, FormItem } from '@/components/ui/form';
import { Input } from '@/components/ui/input';
import { MyInput } from '@/components/design-system/input';
import { MyButton } from '@/components/design-system/button';
import { CodeBoxes, codeBox, OtherWays, QuietLink, Working } from '../ui/sign-in-parts';

// Removed unused auth imports
import { LOGIN_OTP, REQUEST_OTP } from '@/constants/urls';
import { handleLoginFlow, navigateFromLoginFlow } from '@/lib/auth/loginFlowHandler';
import { trackEvent } from '@/lib/amplitude';
import { getCachedInstituteBranding } from '@/services/domain-routing';
import { uniformAuthAnswer } from '@/lib/auth/uniform-auth-answer';

const buildEmailSchema = (t: TFunction) =>
    z.object({
        email: z.string().email({ message: t('invalidEmail') }),
    });

const otpSchema = z.object({
    otp: z
        .array(z.string())
        .length(6)
        .transform((val) => val.join('')),
});

type EmailFormValues = { email: string };
type OtpFormValues = { otp: string[] };

export function EmailLogin({
    onSwitchToUsername,
    onSwitchToPhone,
    allowUsernamePasswordAuth: allowUsernamePasswordAuthProp,
    allowPhoneAuth: allowPhoneAuthProp,
}: {
    onSwitchToUsername: () => void;
    onSwitchToPhone?: () => void;
    allowUsernamePasswordAuth?: boolean;
    allowPhoneAuth?: boolean;
}) {
    const { t } = useTranslation('loginEmailOtpForm');
    const [isOtpSent, setIsOtpSent] = useState(false);
    const [email, setEmail] = useState('');
    const [timer, setTimer] = useState(0);
    const timerRef = useRef<NodeJS.Timeout | null>(null);
    const navigate = useNavigate();
    const queryClient = useQueryClient();
    const otpInputRefs = useRef<(HTMLInputElement | null)[]>([]);
    const [isLoading, setIsLoading] = useState(false);
    const [allowSignup, setAllowSignup] = useState(false);
    const [allowUsernamePasswordAuth, setAllowUsernamePasswordAuth] = useState(false);
    const [allowPhoneAuth, setAllowPhoneAuth] = useState(false);

    const emailForm = useForm<EmailFormValues>({
        resolver: zodResolver(buildEmailSchema(t)),
        defaultValues: {
            email: '',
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
        try {
            const cached = getCachedInstituteBranding();
            if (cached) {
                setAllowSignup(cached.allowSignup !== false);
                setAllowUsernamePasswordAuth(cached.allowUsernamePasswordAuth !== false);
                setAllowPhoneAuth(cached.allowPhoneAuth !== false);
            }
        } catch (_e) {
            // ignore
        }
        return () => {
            if (timerRef.current) clearInterval(timerRef.current);
        };
    }, []);

    const otpForm = useForm<OtpFormValues>({
        resolver: zodResolver(otpSchema),
        defaultValues: {
            otp: Array(6).fill(''),
        },
    });

    const sendOtpMutation = useMutation({
        mutationFn: (email: string) => {
            // institute_id decides which sender address and branding the OTP mail goes out with.
            // Without it the backend falls back to support@vacademy.io and Vacademy branding, so a
            // white-labelled portal mails its admins under the wrong name. The phone login on this
            // same page already reads the institute from the resolved domain branding.
            const instituteId = getCachedInstituteBranding()?.instituteId;
            return axios.post(
                REQUEST_OTP,
                {
                    email,
                    client_name: 'ADMIN',
                    ...(instituteId && { institute_id: instituteId }),
                    ...(hostProduct() && { product: hostProduct()?.key }),
                },
                {
                    headers: {
                        'Content-Type': 'application/json',
                        Accept: '*/*',
                    },
                }
            );
        },
        onMutate: () => {
            setIsLoading(true);
        },
        onSuccess: (response) => {
            setIsLoading(false);
            setIsOtpSent(true);
            startTimer();
            // Switch on in auth_service: the same "if an account exists" answer for every email.
            toast.success(uniformAuthAnswer(response?.data) ?? t('toast.otpSent'));
        },
        onError: () => {
            setIsLoading(false);
            toast.error(t('toast.emailNotRegistered'), {
                description: t('toast.emailNotRegisteredDescription'),
                duration: 3000,
            });
        },
    });

    const verifyOtpMutation = useMutation({
        mutationFn: (data: { email: string; otp: string }) => {
            // Prepare request body according to backend API specification
            const requestBody = {
                user_name: data.email, // Using email as username
                password: '', // Empty password for OTP login
                client_name: 'ADMIN', // Client identifier
                institute_id: '', // Will be determined by backend
                email: data.email,
                otp: data.otp,
            };

            return axios.post(LOGIN_OTP, requestBody, {
                headers: {
                    'Content-Type': 'application/json',
                    Accept: '*/*',
                },
            });
        },
        onSuccess: async (response) => {
            // Track successful login
            trackEvent('Login Success', {
                login_method: 'email_otp',
                timestamp: new Date().toISOString(),
            });

            // Use centralized login flow
            const result = await handleLoginFlow({
                loginMethod: 'email_otp',
                accessToken: response.data.accessToken,
                refreshToken: response.data.refreshToken,
                queryClient,
            });

            if (result.shouldShowInstituteSelection) {
                // For email OTP, we'll redirect to institute selection page
                window.location.href = '/login?showInstituteSelection=true';
            } else {
                navigateFromLoginFlow(result);
            }
        },
        onError: () => {
            toast.error(t('toast.invalidOtp'), {
                description: t('toast.invalidOtpDescription'),
                duration: 3000,
            });
            otpForm.reset();
        },
    });

    // A code signs in once, so a double tap must not send it twice.
    const verifying = useRef(false);
    const verifyOnce = (data: { email: string; otp: string }) => {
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

    const onEmailSubmit = (data: EmailFormValues) => {
        setEmail(data.email);
        sendOtpMutation.mutate(data.email);
    };

    const onOtpSubmit = () => {
        const otpArray = otpForm.getValues().otp;
        if (otpArray.every((val) => val !== '')) {
            verifyOnce({
                email,
                otp: otpArray.join(''),
            });
        } else {
            setIsLoading(false);
            toast.error(t('toast.fillAllOtpFields'));
        }
    };

    const handleOtpPaste = (e: React.ClipboardEvent<HTMLInputElement>) => {
        e.preventDefault();

        const pastedData = e.clipboardData.getData('text');
        const digits = pastedData.replace(/[^0-9]/g, '').split('');
        const validDigits = digits.slice(0, 6);

        if (validDigits.length > 0) {
            const newOtp = Array(6).fill('');

            validDigits.forEach((digit, index) => {
                newOtp[index] = digit;
            });

            otpForm.setValue('otp', newOtp);

            const nextEmptyIndex = validDigits.length < 6 ? validDigits.length : 5;
            otpInputRefs.current[nextEmptyIndex]?.focus();
        }
    };

    const handleBackToEmail = () => {
        setIsOtpSent(false);
        setTimer(0);
        otpForm.reset();
    };

    const handleOtpChange = (element: HTMLInputElement, index: number) => {
        const value = element.value;
        if (value) {
            const newOtp = [...otpForm.getValues().otp];
            newOtp[index] = value.substring(0, 1);
            otpForm.setValue('otp', newOtp);

            if (index < 5 && value.length === 1) {
                otpInputRefs.current[index + 1]?.focus();
            }
        }
    };

    const handleOtpKeyDown = (e: React.KeyboardEvent<HTMLInputElement>, index: number) => {
        const currentValue = otpForm.getValues().otp[index];

        if (e.key === 'Backspace') {
            if (!currentValue && index > 0) {
                const newOtp = [...otpForm.getValues().otp];
                newOtp[index - 1] = '';
                otpForm.setValue('otp', newOtp);
                otpInputRefs.current[index - 1]?.focus();
            } else if (currentValue) {
                const newOtp = [...otpForm.getValues().otp];
                newOtp[index] = '';
                otpForm.setValue('otp', newOtp);
            }
        }
    };

    return (
        <div className="flex w-full flex-col gap-4">
            {!isOtpSent ? (
                <Form {...emailForm}>
                    <form
                        onSubmit={emailForm.handleSubmit(onEmailSubmit)}
                        className="flex w-full flex-col gap-4"
                    >
                        <FormField
                            control={emailForm.control}
                            name="email"
                            render={({ field }) => (
                                <FormItem>
                                    <FormControl>
                                        <MyInput
                                            inputType="email"
                                            inputPlaceholder={t('emailPlaceholder')}
                                            input={field.value}
                                            onChangeFunction={field.onChange}
                                            error={emailForm.formState.errors.email?.message}
                                            required={true}
                                            size="large"
                                            label={t('emailLabel')}
                                            // Real login identifier — keep browser fill.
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
                            buttonType="primary"
                            layoutVariant="default"
                            disabled={isLoading}
                            className="h-10 w-full"
                        >
                            {isLoading ? (
                                <Working>{t('sendingCode')}</Working>
                            ) : (
                                t('sendVerificationCode')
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
                            <h2 className="text-title text-neutral-900">{t('checkYourEmail')}</h2>
                            <p className="text-body text-neutral-600">
                                {t('codeSentTo')}{' '}
                                <span className="break-all font-medium text-neutral-900">
                                    {email}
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
                        {otpForm.formState.errors.otp && (
                            <p role="alert" className="text-caption text-danger-600">
                                {t('validOtpRequired')}
                            </p>
                        )}
                        <MyButton
                            type="submit"
                            scale="large"
                            buttonType="primary"
                            layoutVariant="default"
                            disabled={
                                !otpForm.getValues().otp.every((value) => value !== '') || isLoading
                            }
                            className="h-10 w-full"
                        >
                            {isLoading ? <Working>{t('verifying')}</Working> : t('verifyAndSignIn')}
                        </MyButton>
                        <OtherWays>
                            <QuietLink onClick={handleBackToEmail}>{t('backToEmail')}</QuietLink>
                            <QuietLink
                                onClick={() => timer === 0 && sendOtpMutation.mutate(email)}
                                disabled={timer > 0}
                            >
                                {timer > 0 ? t('resendIn', { count: timer }) : t('resendCode')}
                            </QuietLink>
                        </OtherWays>
                    </form>
                </Form>
            )}

            {((allowUsernamePasswordAuthProp ?? allowUsernamePasswordAuth) ||
                ((allowPhoneAuthProp ?? allowPhoneAuth) && onSwitchToPhone)) && (
                <OtherWays>
                    {(allowUsernamePasswordAuthProp ?? allowUsernamePasswordAuth) && (
                        <QuietLink onClick={onSwitchToUsername}>
                            {t('preferUsernameLogin')}
                        </QuietLink>
                    )}
                    {(allowPhoneAuthProp ?? allowPhoneAuth) && onSwitchToPhone && (
                        <QuietLink onClick={onSwitchToPhone}>{t('usePhoneOtpInstead')}</QuietLink>
                    )}
                </OtherWays>
            )}

            {(allowSignup || !!hostProduct()) && (
                <p className="text-center text-body text-neutral-600">
                    {t('noAccount')}{' '}
                    <QuietLink
                        onClick={() => {
                            const ownProduct = hostProduct();
                            if (ownProduct) {
                                navigate({
                                    to: '/signup/start',
                                    search: { product: ownProduct.key },
                                });
                            } else {
                                navigate({ to: '/signup' });
                            }
                        }}
                    >
                        {t('createOne')}
                    </QuietLink>
                </p>
            )}
        </div>
    );
}
