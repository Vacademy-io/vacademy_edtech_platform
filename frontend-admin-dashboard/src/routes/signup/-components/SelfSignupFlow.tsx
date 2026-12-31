import { useEffect, useMemo, useState } from 'react';
import { FormProvider, useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { useMutation, useQuery } from '@tanstack/react-query';
import { Link } from '@tanstack/react-router';
import { useTranslation } from 'react-i18next';
import { CheckCircle, EnvelopeSimple, GoogleLogo, WhatsappLogo } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { MyInput } from '@/components/design-system/input';
import PhoneInputField from '@/components/design-system/phone-input-field';
import SelectField from '@/components/design-system/select-field';
import { FormControl, FormField, FormItem } from '@/components/ui/form';
import { handleLoginFlow } from '@/lib/auth/loginFlowHandler';
import { phoneSchema } from '@/lib/phone-validation';
import { isNative } from '@/native/platform';
import { INDIAN_GST_STATES } from '@/services/ai-credits/credit-pack-services';
import { DashboardLoader } from '@/components/core/dashboard-loader';
import { cn } from '@/lib/utils';
import { clearPlanBuyIntent, isPaidPlanKey, rememberPlanBuyIntent } from '@/lib/plan-buy-intent';
import { markWelcomeTutorial } from '@/routes/evalezy/-lib/tutorials';
import { countryNames, guessCountry, INDIA } from '../-lib/countries';
import {
    completeSignup,
    consumeGoogleReturn,
    fetchProductOffer,
    fetchSignupConfig,
    requestPhoneOtp,
    requestSignupOtp,
    signupErrorMessage,
    startGoogleSignup,
    verifyPhoneOtp,
    verifySignupOtp,
    type SignupContext,
    type SignupProductConfig,
    type SignupTokens,
} from '../-services/self-signup';

export const MAX_RESENDS = 3;
export const RESEND_SECONDS = 30;

/** 'phone' and 'phoneOtp' only for products that verify a phone (Telleo). */
type Step = 'method' | 'otp' | 'phone' | 'phoneOtp' | 'details';

/** "real_estate" -> "Real estate", for business types the translations do not list. */
const humanise = (value: string) => {
    const words = value.replace(/_/g, ' ');
    return words.charAt(0).toUpperCase() + words.slice(1);
};

/** Digits with the country code; a bare 10-digit number is Indian. */
const phoneDigits = (raw: string) => {
    const digits = raw.replace(/\D/g, '');
    if (digits.length === 10) return `91${digits}`;
    if (digits.length === 11 && digits.startsWith('0')) return `91${digits.slice(1)}`;
    return digits;
};

const INSTITUTE_TYPES = ['school', 'coaching', 'college', 'university', 'company', 'other'];
/** What each answer stores as the teacher count. */
const TEACHER_BANDS = [1, 5, 15, 16];

export const enterApp = async (
    tokens: SignupTokens,
    appPath: string,
    { newAccount = false }: { newAccount?: boolean } = {}
) => {
    await handleLoginFlow({
        loginMethod: 'signup',
        accessToken: tokens.accessToken,
        refreshToken: tokens.refreshToken,
    });
    // A new account (trial, demo or buy) is offered the 2-minute tutorial on its first screen.
    if (newAccount) markWelcomeTutorial();
    window.location.href = appPath;
};

/**
 * Sign up and start a trial, on the website and in the app: prove the email (Google, or a code
 * by email), set a username and password unless Google is the login, tell us about the institute.
 */
export const SelfSignupFlow = ({ context, buy }: { context: SignupContext; buy?: string }) => {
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
    return <SignupSteps context={context} product={config.data} buy={buy} />;
};

const SignupSteps = ({
    context,
    product,
    buy,
}: {
    context: SignupContext;
    product: SignupProductConfig;
    /** ?buy=<plan> from the website's Buy button; ?plan= alone is still a trial. */
    buy?: string;
}) => {
    const { t } = useTranslation('evalezy');
    // Credits shown only when the dashboard sets them; a failed read keeps the plain line.
    const offer = useQuery({
        queryKey: ['PRODUCT_OFFER', context.product],
        queryFn: () => fetchProductOffer(context.product),
        retry: false,
        staleTime: 60_000,
    });
    const google = useMemo(() => consumeGoogleReturn(), []);
    // "Buy <plan>" on the website: same sign-up, then the app opens that plan's checkout.
    const buyPlan = isPaidPlanKey(buy) ? buy.trim().toLowerCase() : null;
    // The proven phone guards the free trial; a buyer gets no trial, so types the phone like Evalezy.
    const needsPhone = !!product.phone_verification_required && !buyPlan;
    /** Where the visitor goes once the email is proven. */
    const afterEmail: Step = needsPhone ? 'phone' : 'details';
    const [step, setStep] = useState<Step>(google?.signupToken ? afterEmail : 'method');
    const [email, setEmail] = useState(google?.email ?? '');
    const [otp, setOtp] = useState('');
    const [signupToken, setSignupToken] = useState(google?.signupToken ?? '');
    const [phone, setPhone] = useState('');
    // Asked on the first screen with the email, so a person who stops there can be reached.
    const [fullName, setFullName] = useState('');
    const [instituteName, setInstituteName] = useState('');
    const [phoneOtp, setPhoneOtp] = useState('');
    const [verifiedPhone, setVerifiedPhone] = useState<string | null>(null);
    const [error, setError] = useState<string | null>(null);
    const [googleFailed, setGoogleFailed] = useState(!!google?.failed);
    const [resendsLeft, setResendsLeft] = useState(MAX_RESENDS);
    const [resendIn, setResendIn] = useState(0);
    const viaGoogle = !!google?.signupToken;
    const buyPlanName = buyPlan
        ? offer.data?.plans?.find((p) => p.key?.toLowerCase() === buyPlan)?.name ??
          buyPlan.charAt(0).toUpperCase() + buyPlan.slice(1)
        : null;

    // Remembered, so it survives Google, or "I already have an account" → log in.
    useEffect(() => {
        if (buyPlan) rememberPlanBuyIntent(buyPlan, context.product);
        else clearPlanBuyIntent();
    }, [buyPlan, context.product]);

    // A Google account that already has a workspace comes back signed in.
    useEffect(() => {
        if (google?.tokens) void enterApp(google.tokens, product.app_path);
    }, [google, product.app_path]);

    useEffect(() => {
        if (resendIn <= 0) return;
        const timer = setTimeout(() => setResendIn((s) => s - 1), 1000);
        return () => clearTimeout(timer);
    }, [resendIn]);

    const onFail = (fallback: string) => (err: unknown) =>
        setError(signupErrorMessage(err) ?? fallback);

    const sendCode = useMutation({
        mutationFn: () =>
            requestSignupOtp(context.product, email.trim(), {
                ...context,
                full_name: fullName.trim() || undefined,
                phone: phoneDigits(phone) || undefined,
                institute_name: instituteName.trim() || undefined,
                country: guessCountry(phoneDigits(phone)) || undefined,
                buy: buyPlan ?? undefined,
            }),
        onSuccess: () => {
            setError(null);
            setGoogleFailed(false);
            setResendIn(RESEND_SECONDS);
            setStep('otp');
        },
        onError: onFail(t('signup.sendFailed')),
    });

    const checkCode = useMutation({
        mutationFn: () => verifySignupOtp(context.product, email.trim(), otp.trim()),
        onSuccess: (token) => {
            setSignupToken(token);
            setError(null);
            setStep(afterEmail);
        },
        onError: onFail(t('signup.codeWrong')),
    });

    const sendPhoneCode = useMutation({
        mutationFn: () => requestPhoneOtp(context.product, signupToken, phoneDigits(phone)),
        onSuccess: () => {
            setError(null);
            setResendIn(RESEND_SECONDS);
            setStep('phoneOtp');
        },
        onError: onFail(t('signup.sendFailed')),
    });

    const checkPhoneCode = useMutation({
        mutationFn: () =>
            verifyPhoneOtp(context.product, signupToken, phoneDigits(phone), phoneOtp.trim()),
        onSuccess: (token) => {
            setSignupToken(token);
            setVerifiedPhone(phoneDigits(phone));
            setError(null);
            setStep('details');
        },
        onError: onFail(t('signup.codeWrong')),
    });

    const phoneValid = /^\d{10,15}$/.test(phoneDigits(phone));

    const emailValid = /^[^@\s]+@[^@\s]+\.[^@\s]{2,}$/.test(email.trim());
    const startValid =
        emailValid && fullName.trim().length > 0 && instituteName.trim().length > 0 && phoneValid;
    const companyWording = !!product.institute_types?.length;

    if (google?.tokens) {
        return <Shell product={product} title={t('signup.signingIn')} />;
    }

    return (
        <Shell
            product={product}
            buySteps={!!buyPlan}
            title={
                buyPlanName
                    ? t('signup.buyTitle', { plan: buyPlanName })
                    : step === 'details'
                      ? needsPhone
                          ? t('signup.detailsTitleBusiness', 'About you and your business')
                          : t('signup.detailsTitle')
                      : step === 'phone' || step === 'phoneOtp'
                        ? t('signup.phoneTitle', 'Verify your phone')
                        : t('signup.title')
            }
            subtitle={
                buyPlanName
                    ? step === 'details'
                        ? t('signup.buyDetailsSubtitle', { plan: buyPlanName })
                        : t('signup.buySubtitle')
                    : step === 'details'
                      ? t('signup.detailsSubtitle', { days: product.trial_days })
                      : step === 'phone' || step === 'phoneOtp'
                        ? t(
                              'signup.phoneSubtitle',
                              'During the trial your AI agent calls this number, so you can hear it for yourself.'
                          )
                        : offer.data?.demo_credits != null
                          ? product.product === 'evalezy'
                              ? t('signup.subtitleCredits', {
                                    days: product.trial_days,
                                    credits: offer.data.demo_credits,
                                })
                              : t('signup.subtitleCreditsGeneric', {
                                    days: product.trial_days,
                                    credits: offer.data.demo_credits,
                                    defaultValue:
                                        '{{days}} days free with {{credits}} credits. No card needed.',
                                })
                          : t('signup.subtitle', { days: product.trial_days })
            }
        >
            {(error || googleFailed) && (
                <p
                    role="alert"
                    className="rounded-md bg-danger-50 p-2 text-caption text-danger-700"
                >
                    {error ?? t('signup.googleFailed')}
                </p>
            )}

            {step === 'method' && (
                <div className="flex flex-col gap-4">
                    {/* Google refuses sign-in inside an app's WebView, and the way back needs the app link. */}
                    {!isNative() && (
                        <>
                            <MyButton
                                type="button"
                                buttonType="secondary"
                                scale="large"
                                className="w-full"
                                onClick={() => startGoogleSignup(context, buyPlan)}
                            >
                                <GoogleLogo size={18} weight="bold" />
                                {t('signup.google')}
                            </MyButton>
                            <div className="flex items-center gap-3 text-caption text-neutral-400">
                                <span className="h-px flex-1 bg-neutral-200" />
                                {t('signup.orWord')}
                                <span className="h-px flex-1 bg-neutral-200" />
                            </div>
                        </>
                    )}
                    <form
                        className="flex flex-col gap-3"
                        onSubmit={(event) => {
                            event.preventDefault();
                            if (startValid) sendCode.mutate();
                        }}
                    >
                        <MyInput
                            label={t('signup.fullName')}
                            required
                            inputType="text"
                            autoComplete="name"
                            input={fullName}
                            onChangeFunction={(e) => setFullName(e.target.value)}
                            className="w-full sm:w-full"
                        />
                        <MyInput
                            label={t('signup.phone')}
                            required
                            inputType="tel"
                            autoComplete="tel"
                            inputPlaceholder="+91 98765 43210"
                            input={phone}
                            onChangeFunction={(e) => setPhone(e.target.value.replace(/[^\d+\s-]/g, ''))}
                            className="w-full sm:w-full"
                        />
                        <MyInput
                            label={
                                companyWording
                                    ? t('signup.companyName', 'Company name')
                                    : t('signup.instituteName')
                            }
                            required
                            inputType="text"
                            autoComplete="organization"
                            input={instituteName}
                            onChangeFunction={(e) => setInstituteName(e.target.value)}
                            className="w-full sm:w-full"
                        />
                        <MyInput
                            label={t('signup.email')}
                            required
                            inputType="email"
                            inputPlaceholder={t('signup.emailPlaceholder')}
                            input={email}
                            onChangeFunction={(e) => setEmail(e.target.value)}
                            className="w-full sm:w-full"
                        />
                        <MyButton
                            type="submit"
                            buttonType="primary"
                            scale="large"
                            className="w-full"
                            disabled={!startValid || sendCode.isPending}
                        >
                            <EnvelopeSimple size={18} />
                            {sendCode.isPending ? t('signup.sending') : t('signup.sendCode')}
                        </MyButton>
                    </form>
                    <p className="text-center text-body text-neutral-500">
                        {t('signup.haveAccount')}{' '}
                        <Link to="/login" className="font-medium text-primary-500">
                            {t('signup.logIn')}
                        </Link>
                    </p>
                </div>
            )}

            {step === 'otp' && (
                <form
                    className="flex flex-col gap-3"
                    onSubmit={(event) => {
                        event.preventDefault();
                        if (otp.trim().length >= 4) checkCode.mutate();
                    }}
                >
                    <p className="text-body text-neutral-600">
                        {t('signup.codeSent', { email: email.trim() })}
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
                        className="w-full sm:w-full"
                    />
                    <MyButton
                        type="submit"
                        buttonType="primary"
                        scale="large"
                        className="w-full"
                        disabled={otp.trim().length < 4 || checkCode.isPending}
                    >
                        {checkCode.isPending ? t('signup.checking') : t('signup.verify')}
                    </MyButton>
                    <div className="flex items-center justify-between text-body">
                        <button
                            type="button"
                            className="text-neutral-500"
                            onClick={() => {
                                setOtp('');
                                setError(null);
                                setStep('method');
                            }}
                        >
                            {t('signup.changeEmail')}
                        </button>
                        <button
                            type="button"
                            className="font-medium text-primary-500 disabled:text-neutral-400"
                            disabled={resendIn > 0 || resendsLeft === 0 || sendCode.isPending}
                            onClick={() => {
                                setResendsLeft((n) => n - 1);
                                sendCode.mutate();
                            }}
                        >
                            {resendIn > 0
                                ? t('signup.resendIn', { seconds: resendIn })
                                : t('signup.resend')}
                        </button>
                    </div>
                </form>
            )}

            {step === 'phone' && (
                <form
                    className="flex flex-col gap-3"
                    onSubmit={(event) => {
                        event.preventDefault();
                        if (phoneValid) sendPhoneCode.mutate();
                    }}
                >
                    <MyInput
                        label={t('signup.whatsappNumber', 'WhatsApp number')}
                        required
                        inputType="tel"
                        autoComplete="tel"
                        inputPlaceholder="+91 98765 43210"
                        input={phone}
                        onChangeFunction={(e) => setPhone(e.target.value.replace(/[^\d+\s-]/g, ''))}
                        className="w-full sm:w-full"
                    />
                    <MyButton
                        type="submit"
                        buttonType="primary"
                        scale="large"
                        className="w-full"
                        disabled={!phoneValid || sendPhoneCode.isPending}
                    >
                        <WhatsappLogo size={18} />
                        {sendPhoneCode.isPending
                            ? t('signup.sending')
                            : t('signup.sendWhatsappCode', 'Send code on WhatsApp')}
                    </MyButton>
                </form>
            )}

            {step === 'phoneOtp' && (
                <form
                    className="flex flex-col gap-3"
                    onSubmit={(event) => {
                        event.preventDefault();
                        if (phoneOtp.trim().length >= 4) checkPhoneCode.mutate();
                    }}
                >
                    <p className="text-body text-neutral-600">
                        {t('signup.whatsappCodeSent', {
                            phone: `+${phoneDigits(phone)}`,
                            defaultValue: 'We sent a code on WhatsApp to {{phone}}.',
                        })}
                    </p>
                    <MyInput
                        label={t('signup.code')}
                        required
                        inputType="tel"
                        autoComplete="one-time-code"
                        input={phoneOtp}
                        onChangeFunction={(e) =>
                            setPhoneOtp(e.target.value.replace(/\D/g, '').slice(0, 6))
                        }
                        className="w-full sm:w-full"
                    />
                    <MyButton
                        type="submit"
                        buttonType="primary"
                        scale="large"
                        className="w-full"
                        disabled={phoneOtp.trim().length < 4 || checkPhoneCode.isPending}
                    >
                        {checkPhoneCode.isPending
                            ? t('signup.checking')
                            : t('signup.verifyPhone', 'Verify phone')}
                    </MyButton>
                    <div className="flex items-center justify-between text-body">
                        <button
                            type="button"
                            className="text-neutral-500"
                            onClick={() => {
                                setPhoneOtp('');
                                setError(null);
                                setStep('phone');
                            }}
                        >
                            {t('signup.changePhone', 'Change number')}
                        </button>
                        <button
                            type="button"
                            className="font-medium text-primary-500 disabled:text-neutral-400"
                            disabled={resendIn > 0 || sendPhoneCode.isPending}
                            onClick={() => sendPhoneCode.mutate()}
                        >
                            {resendIn > 0
                                ? t('signup.resendIn', { seconds: resendIn })
                                : t('signup.resend')}
                        </button>
                    </div>
                </form>
            )}

            {step === 'details' && (
                <DetailsForm
                    context={context}
                    product={product}
                    signupToken={signupToken}
                    email={email.trim()}
                    googleName={google?.name}
                    viaGoogle={viaGoogle}
                    verifiedPhone={verifiedPhone}
                    startName={fullName.trim()}
                    startInstitute={instituteName.trim()}
                    startPhone={phoneValid ? phoneDigits(phone) : null}
                    buying={!!buyPlan}
                    buyPlan={buyPlan}
                    onError={setError}
                />
            )}
        </Shell>
    );
};

/** Choose plan (done) → Create account (here) → Pay, so a buyer expects the payment screen. */
const BuySteps = () => {
    const { t } = useTranslation('evalezy');
    const steps = [t('signup.steps.plan'), t('signup.steps.account'), t('signup.steps.pay')];
    return (
        <ol className="flex flex-wrap items-center gap-x-2 gap-y-1 text-caption text-neutral-500">
            {steps.map((label, i) => (
                <li key={label} className="flex items-center gap-2">
                    <span
                        className={cn(
                            'flex size-5 items-center justify-center rounded-full text-caption font-semibold',
                            i === 0 && 'bg-success-100 text-success-700',
                            i === 1 && 'bg-primary-500 text-white',
                            i === 2 && 'bg-neutral-100 text-neutral-500'
                        )}
                    >
                        {i === 0 ? <CheckCircle size={12} weight="bold" /> : i + 1}
                    </span>
                    <span className={cn(i === 1 && 'font-semibold text-neutral-800')}>{label}</span>
                    {i < steps.length - 1 && <span className="text-neutral-300">→</span>}
                </li>
            ))}
        </ol>
    );
};

export const Shell = ({
    product,
    title,
    subtitle,
    buySteps,
    children,
}: {
    product?: SignupProductConfig;
    title: string;
    subtitle?: string;
    buySteps?: boolean;
    children?: React.ReactNode;
}) => (
    <main className="min-h-screen-safe flex w-full min-w-0 flex-col items-center bg-neutral-50 p-4 sm:justify-center">
        <div className="flex w-full max-w-md flex-col gap-4 rounded-lg border border-neutral-200 bg-white p-5 sm:p-6">
            {product?.logo_url && (
                <img src={product.logo_url} alt={product.display_name} className="h-8 w-fit" />
            )}
            {buySteps && <BuySteps />}
            <div className="flex flex-col gap-1">
                <h1 className="text-h3 font-semibold text-neutral-800">{title}</h1>
                {subtitle && <p className="text-body text-neutral-500">{subtitle}</p>}
            </div>
            {children}
        </div>
    </main>
);

const DetailsForm = ({
    context,
    product,
    signupToken,
    email,
    googleName,
    viaGoogle,
    verifiedPhone,
    startName,
    startInstitute,
    startPhone,
    buying,
    buyPlan,
    onError,
}: {
    context: SignupContext;
    product: SignupProductConfig;
    signupToken: string;
    email: string;
    googleName?: string;
    viaGoogle: boolean;
    /** Proven by a WhatsApp code: shown, not asked for again (the server uses the proven one). */
    verifiedPhone: string | null;
    /** Typed on the first screen (email path): used as they are, not asked for again. */
    startName?: string;
    startInstitute?: string;
    startPhone?: string | null;
    buying: boolean;
    /** "Buy <plan>": sent so the account gets no free trial and opens on that plan's payment. */
    buyPlan?: string | null;
    onError: (message: string | null) => void;
}) => {
    const { t } = useTranslation('evalezy');
    const businessTypes = product.institute_types?.length ? product.institute_types : null;
    const askTeachers = !product.hide_teachers;
    // The phone from the first screen stands unless a WhatsApp code proved another one.
    const knownPhone = verifiedPhone ?? startPhone ?? null;
    const countries = useMemo(() => countryNames(), []);
    const schema = useMemo(
        () =>
            z.object({
                fullName: z.string().trim().min(1, t('signup.required')),
                phone: knownPhone
                    ? z.string().optional()
                    : phoneSchema({ required: true, label: t('signup.phone') }),
                username: viaGoogle
                    ? z.string().optional()
                    : z
                          .string()
                          .trim()
                          .regex(/^[A-Za-z0-9._-]{4,40}$/, t('signup.usernameInvalid')),
                password: viaGoogle
                    ? z.string().optional()
                    : z.string().min(8, t('signup.passwordShort')),
                instituteName: z.string().trim().min(1, t('signup.required')),
                instituteType: z.string().min(1, t('signup.required')),
                teachers: askTeachers
                    ? z.string().min(1, t('signup.required'))
                    : z.string().optional(),
                city: z.string().trim().min(1, t('signup.required')),
                country: z.string().min(1, t('signup.required')),
                // An Indian state is needed for GST; elsewhere the region is free text and optional.
                state: z.string().trim().optional(),
            })
            .superRefine((values, ctx) => {
                if (values.country === INDIA && !values.state) {
                    ctx.addIssue({
                        code: z.ZodIssueCode.custom,
                        path: ['state'],
                        message: t('signup.required'),
                    });
                }
            }),
        [t, viaGoogle, knownPhone, askTeachers]
    );
    type Values = z.infer<typeof schema>;
    const form = useForm<Values>({
        resolver: zodResolver(schema),
        defaultValues: {
            fullName: startName || googleName || '',
            phone: '',
            username: email ? email.split('@')[0]?.replace(/[^A-Za-z0-9._-]/g, '') : '',
            password: '',
            instituteName: startInstitute ?? '',
            instituteType: '',
            teachers: '',
            city: '',
            country: guessCountry(knownPhone),
            state: '',
        },
    });
    const country = form.watch('country');

    const create = useMutation({
        mutationFn: (values: Values) =>
            completeSignup(context, {
                signup_token: signupToken,
                full_name: values.fullName,
                phone: knownPhone ?? values.phone ?? '',
                username: viaGoogle ? undefined : values.username,
                password: viaGoogle ? undefined : values.password,
                institute_name: values.instituteName,
                institute_type: values.instituteType,
                city: values.city,
                state: values.state ?? '',
                country: values.country,
                teachers: askTeachers ? Number(values.teachers) : undefined,
                ...(buyPlan ? { buy: buyPlan } : {}),
            }),
        onSuccess: (tokens) => enterApp(tokens, product.app_path, { newAccount: true }),
        onError: (error) => onError(signupErrorMessage(error) ?? t('signup.createFailed')),
    });

    const textField = (
        name: 'fullName' | 'username' | 'password' | 'instituteName' | 'city' | 'state',
        label: string,
        inputType = 'text',
        required = true
    ) => (
        <FormField
            control={form.control}
            name={name}
            render={({ field }) => (
                <FormItem>
                    <FormControl>
                        <MyInput
                            label={label}
                            required={required}
                            inputType={inputType}
                            input={field.value ?? ''}
                            onChangeFunction={field.onChange}
                            error={form.formState.errors[name]?.message}
                            className="w-full sm:w-full"
                        />
                    </FormControl>
                </FormItem>
            )}
        />
    );

    return (
        <FormProvider {...form}>
            <form
                className="flex flex-col gap-3"
                onSubmit={form.handleSubmit((values) => {
                    onError(null);
                    create.mutate(values);
                })}
            >
                {email && (
                    <MyInput
                        label={t('signup.email')}
                        inputType="email"
                        input={email}
                        onChangeFunction={() => undefined}
                        disabled
                        className="w-full sm:w-full"
                    />
                )}
                {!startName && textField('fullName', t('signup.fullName'))}
                {startPhone && !verifiedPhone ? null : verifiedPhone ? (
                    <MyInput
                        label={t('signup.phoneVerified', 'Phone number (verified)')}
                        inputType="tel"
                        input={`+${verifiedPhone}`}
                        onChangeFunction={() => undefined}
                        disabled
                        className="w-full sm:w-full"
                    />
                ) : (
                    <PhoneInputField
                        label={t('signup.phone')}
                        name="phone"
                        placeholder={t('signup.phone')}
                        control={form.control}
                        required
                        validate={false}
                    />
                )}
                {!viaGoogle && textField('username', t('signup.username'))}
                {!viaGoogle && textField('password', t('signup.password'), 'password')}
                {!startInstitute &&
                    textField(
                        'instituteName',
                        businessTypes
                            ? t('signup.companyName', 'Company name')
                            : t('signup.instituteName')
                    )}
                <SelectField
                    className="sm:w-full"
                    label={
                        businessTypes
                            ? t('signup.businessType', 'Type of business')
                            : t('signup.instituteType')
                    }
                    name="instituteType"
                    required
                    control={form.control}
                    options={(businessTypes ?? INSTITUTE_TYPES).map((value) => ({
                        _id: value,
                        value,
                        label: businessTypes
                            ? t(`signup.businessTypes.${value}`, humanise(value))
                            : t(`signup.types.${value}`),
                    }))}
                />
                {askTeachers && (
                    <SelectField
                        className="sm:w-full"
                        label={t('signup.teachers')}
                        name="teachers"
                        required
                        control={form.control}
                        options={TEACHER_BANDS.map((value) => ({
                            _id: value,
                            value: String(value),
                            label: t(`signup.teacherBands.b${value}`),
                        }))}
                    />
                )}
                <SelectField
                    className="sm:w-full"
                    label={t('signup.country', 'Country')}
                    name="country"
                    required
                    control={form.control}
                    onSelect={() => form.setValue('state', '')}
                    options={countries.map((name) => ({ _id: name, value: name, label: name }))}
                />
                {textField('city', t('signup.city'))}
                {country === INDIA ? (
                    <SelectField
                        className="sm:w-full"
                        label={t('signup.state')}
                        name="state"
                        required
                        control={form.control}
                        options={INDIAN_GST_STATES.map((s) => ({
                            _id: s.code,
                            value: s.name,
                            label: s.name,
                        }))}
                    />
                ) : (
                    textField('state', t('signup.region', 'State or region'), 'text', false)
                )}
                <p className="flex items-start gap-1 text-caption text-neutral-500">
                    <CheckCircle size={14} className="mt-px shrink-0 text-success-600" />
                    {buying ? t('signup.buyNote') : t('signup.noCard')}
                </p>
                <MyButton
                    type="submit"
                    buttonType="primary"
                    scale="large"
                    className="w-full"
                    disabled={create.isPending}
                >
                    {create.isPending
                        ? t('signup.creating')
                        : buying
                          ? t('signup.buyStart')
                          : t('signup.start', { days: product.trial_days })}
                </MyButton>
            </form>
        </FormProvider>
    );
};
