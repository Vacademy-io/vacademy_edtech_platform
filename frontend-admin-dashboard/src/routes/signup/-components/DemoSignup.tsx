import { useEffect, useMemo, useState } from 'react';
import { FormProvider, useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { useMutation, useQuery } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { CheckCircle } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import PhoneInputField from '@/components/design-system/phone-input-field';
import { FormControl, FormField, FormItem } from '@/components/ui/form';
import { DashboardLoader } from '@/components/core/dashboard-loader';
import { phoneSchema } from '@/lib/phone-validation';
import { cn } from '@/lib/utils';
import { enterApp, MAX_RESENDS, RESEND_SECONDS, Shell } from './SelfSignupFlow';
import {
    fetchProductOffer,
    fetchSignupConfig,
    requestDemoOtp,
    signupErrorMessage,
    startDemo,
    verifySignupOtp,
    type SignupContext,
    type SignupProductConfig,
} from '../-services/self-signup';

/**
 * The one-screen demo: name, email and phone, then the code mailed to that email, and the visitor
 * is in the app with the demo credits. No workspace opens without the code. One account per email
 * (the backend refuses a repeat and points to log in).
 */
export const DemoSignup = ({ context }: { context: SignupContext }) => {
    const { t } = useTranslation('evalezy');
    const config = useQuery({
        queryKey: ['SELF_SIGNUP_CONFIG', context.product],
        queryFn: () => fetchSignupConfig(context.product),
        retry: false,
        staleTime: 60_000,
    });

    if (config.isLoading) return <DashboardLoader />;
    if (!config.data) {
        return (
            <Shell title={t('signup.closedTitle')} subtitle={t('signup.closedBody')}>
                <Link to="/login" className="text-body font-medium text-primary-500">
                    {t('signup.logIn')}
                </Link>
            </Shell>
        );
    }
    return <DemoForm context={context} product={config.data} />;
};

const DemoForm = ({
    context,
    product,
}: {
    context: SignupContext;
    product: SignupProductConfig;
}) => {
    const { t } = useTranslation('evalezy');
    const [error, setError] = useState<string | null>(null);
    const [alreadyRegistered, setAlreadyRegistered] = useState(false);
    const offer = useQuery({
        queryKey: ['PRODUCT_OFFER', context.product],
        queryFn: () => fetchProductOffer(context.product),
        retry: false,
        staleTime: 60_000,
    });
    const credits = offer.data?.demo_portal_credits ?? offer.data?.demo_credits ?? null;

    const schema = useMemo(
        () =>
            z.object({
                fullName: z.string().trim().min(2, t('signup.required')),
                email: z.string().trim().email(t('demo.emailInvalid')),
                phone: phoneSchema({ required: true, label: t('signup.phone') }),
            }),
        [t]
    );
    type Values = z.infer<typeof schema>;
    const form = useForm<Values>({
        resolver: zodResolver(schema),
        defaultValues: { fullName: '', email: '', phone: '' },
    });
    /** The details typed on the first screen, kept while the visitor enters the code. */
    const [sentTo, setSentTo] = useState<Values | null>(null);
    const [otp, setOtp] = useState('');
    // Kept once the code is verified: a retry after a failed start must not spend the code again.
    const [signupToken, setSignupToken] = useState<string | null>(null);
    const [resendsLeft, setResendsLeft] = useState(MAX_RESENDS);
    const [resendIn, setResendIn] = useState(0);

    useEffect(() => {
        if (resendIn <= 0) return;
        const timer = setTimeout(() => setResendIn((s) => s - 1), 1000);
        return () => clearTimeout(timer);
    }, [resendIn]);

    const showError = (fallback: string) => (e: unknown) => {
        const status = (e as { response?: { status?: number } })?.response?.status;
        setAlreadyRegistered(status === 409);
        setError(status === 409 ? t('demo.alreadyUsed') : signupErrorMessage(e) ?? fallback);
    };

    const sendCode = useMutation({
        mutationFn: (values: Values) => requestDemoOtp(context.product, values.email.trim()),
        onSuccess: (_, values) => {
            setSentTo(values);
            setOtp('');
            setSignupToken(null);
            setResendIn(RESEND_SECONDS);
        },
        onError: showError(t('signup.sendFailed')),
    });

    const start = useMutation({
        mutationFn: async (values: Values) => {
            const token =
                signupToken ??
                (await verifySignupOtp(context.product, values.email.trim(), otp.trim()));
            setSignupToken(token);
            return startDemo(context, {
                full_name: values.fullName,
                email: values.email.trim(),
                phone: values.phone ?? '',
                signup_token: token,
            });
        },
        onSuccess: (tokens) => enterApp(tokens, product.app_path, { newAccount: true }),
        onError: showError(t('signup.createFailed')),
    });

    const backToDetails = () => {
        setSentTo(null);
        setOtp('');
        setSignupToken(null);
        setError(null);
        setAlreadyRegistered(false);
    };

    const errorLine = error && (
        <p role="alert" className="text-caption text-danger-600">
            {error}{' '}
            {alreadyRegistered && (
                <Link to="/login" className="font-semibold underline">
                    {t('signup.logIn')}
                </Link>
            )}
        </p>
    );

    const textField = (name: 'fullName' | 'email', label: string, inputType = 'text') => (
        <FormField
            control={form.control}
            name={name}
            render={({ field }) => (
                <FormItem>
                    <FormControl>
                        <MyInput
                            label={label}
                            required
                            inputType={inputType}
                            input={field.value ?? ''}
                            onChangeFunction={field.onChange}
                            error={form.formState.errors[name]?.message}
                            className="h-10 w-full"
                        />
                    </FormControl>
                </FormItem>
            )}
        />
    );

    return (
        <Shell
            product={product}
            title={t('demo.title')}
            subtitle={
                credits != null
                    ? t('demo.subtitleCredits', { days: product.trial_days, credits })
                    : t('demo.subtitle', { days: product.trial_days })
            }
        >
            {sentTo && (
                <form
                    className="flex flex-col gap-3"
                    onSubmit={(event) => {
                        event.preventDefault();
                        if (otp.trim().length < 4 && !signupToken) return;
                        setError(null);
                        setAlreadyRegistered(false);
                        start.mutate(sentTo);
                    }}
                >
                    <p className="text-body text-neutral-600">
                        {t('signup.codeSent', { email: sentTo.email.trim() })}
                    </p>
                    <MyInput
                        label={t('signup.code')}
                        required
                        inputType="tel"
                        autoComplete="one-time-code"
                        input={otp}
                        onChangeFunction={(e) =>
                            setOtp(e.target.value.replace(/\D/g, '').slice(0, 6))
                        }
                        className="h-10 w-full"
                    />
                    {errorLine}
                    <MyButton
                        type="submit"
                        buttonType="primary"
                        scale="large"
                        className="h-10 w-full px-5"
                        disabled={(otp.trim().length < 4 && !signupToken) || start.isPending}
                    >
                        {start.isPending ? t('demo.starting') : t('demo.start')}
                    </MyButton>
                    <div className="flex items-center justify-between text-body">
                        <button type="button" className="text-neutral-500" onClick={backToDetails}>
                            {t('signup.changeEmail')}
                        </button>
                        <button
                            type="button"
                            className="font-medium text-primary-500 disabled:text-neutral-400"
                            disabled={
                                resendIn > 0 ||
                                resendsLeft === 0 ||
                                sendCode.isPending ||
                                !!signupToken
                            }
                            onClick={() => {
                                setResendsLeft((n) => n - 1);
                                setError(null);
                                sendCode.mutate(sentTo);
                            }}
                        >
                            {resendIn > 0
                                ? t('signup.resendIn', { seconds: resendIn })
                                : t('signup.resend')}
                        </button>
                    </div>
                </form>
            )}
            <FormProvider {...form}>
                <form
                    className={cn('flex flex-col gap-3', sentTo && 'hidden')}
                    onSubmit={form.handleSubmit((values) => {
                        setError(null);
                        setAlreadyRegistered(false);
                        sendCode.mutate(values);
                    })}
                >
                    {textField('fullName', t('signup.fullName'))}
                    {textField('email', t('signup.email'), 'email')}
                    <PhoneInputField
                        label={t('signup.phone')}
                        name="phone"
                        placeholder={t('signup.phone')}
                        control={form.control}
                        required
                        validate={false}
                    />
                    {!sentTo && errorLine}
                    <p className="flex items-start gap-1 text-caption text-neutral-500">
                        <CheckCircle size={14} className="mt-px shrink-0 text-success-600" />
                        {t('demo.note')}
                    </p>
                    <MyButton
                        type="submit"
                        buttonType="primary"
                        scale="large"
                        className="h-10 w-full px-5"
                        disabled={sendCode.isPending}
                    >
                        {sendCode.isPending ? t('signup.sending') : t('signup.sendCode')}
                    </MyButton>
                </form>
            </FormProvider>
            <p className="text-center text-caption text-neutral-500">
                {t('signup.haveAccount')}{' '}
                <Link to="/login" className="font-medium text-primary-500">
                    {t('signup.logIn')}
                </Link>
            </p>
        </Shell>
    );
};
