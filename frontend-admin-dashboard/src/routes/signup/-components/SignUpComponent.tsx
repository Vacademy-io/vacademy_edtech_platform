import { Checkbox } from '@/components/ui/checkbox';
import { zodResolver } from '@hookform/resolvers/zod';
import { useForm } from 'react-hook-form';
import { z } from 'zod';
import { Form, FormControl, FormField, FormItem, FormLabel } from '@/components/ui/form';
import { VacademyAssessLogo, VacademyLMSLogo } from '@/svgs';
import { MyButton } from '@/components/design-system/button';
import { useNavigate } from '@tanstack/react-router';
import useOrganizationStore from '../onboarding/-zustand-store/step1OrganizationZustand';
import { useEffect } from 'react';
import { GitHubIcon } from '@/components/icons/GitHubIcon';
import { GoogleIcon } from '@/components/icons/GoogleIcon';
import { handleOAuthSignUp } from '@/hooks/signup/oauth-signup';
import VacademyVoltLogo from '@/components/core/volt-logo';
import VacademyVSmartLogo from '@/components/core/vsmart-logo';
import { SignInFrame } from '@/routes/login/-components/LoginPages/layout/sign-in-frame';
import { OrLine, QuietLink } from '@/routes/login/-components/LoginPages/ui/sign-in-parts';
import { useTranslation } from 'react-i18next';
import type { TFunction } from 'i18next';

const buildItems = (t: TFunction) =>
    [
        { id: 'assess', label: 'Assess', description: t('items.assess.description') },
        { id: 'lms', label: 'LMS', description: t('items.lms.description') },
        { id: 'volt', label: 'Volt', description: t('items.volt.description') },
        { id: 'vsmart', label: 'Vsmart', description: t('items.vsmart.description') },
    ] as const;

const buildFormSchema = (t: TFunction) =>
    z.object({
        items: z
            .record(z.boolean())
            .refine((value) => Object.values(value).some((checked) => checked), {
                message: t('validation.selectAtLeastOne'),
            }),
    });

export function SignUpComponent() {
    const { t } = useTranslation('signupSignUpComponent');
    const navigate = useNavigate();
    const { resetForm } = useOrganizationStore();
    const items = buildItems(t);
    const FormSchema = buildFormSchema(t);

    const form = useForm<z.infer<typeof FormSchema>>({
        resolver: zodResolver(FormSchema),
        defaultValues: {
            items: {
                assess: false,
                lms: false,
                volt: false,
                vsmart: false,
            },
        },
        mode: 'onChange',
    });

    function onSubmit(data: z.infer<typeof FormSchema>) {
        console.log(data);
    }

    useEffect(() => {
        resetForm();
    }, [resetForm]);

    const picked = form.watch('items');
    const nothingPicked = !picked.assess && !picked.lms && !picked.volt && !picked.vsmart;

    return (
        <SignInFrame title={t('heading')} subtitle={t('subheading')}>
            <Form {...form}>
                <form onSubmit={form.handleSubmit(onSubmit)} className="flex w-full flex-col gap-4">
                    <div className="flex flex-col divide-y divide-neutral-200 rounded-lg border border-neutral-200">
                        {items.map((item) => (
                            <FormField
                                key={item.id}
                                control={form.control}
                                name={`items.${item.id}`}
                                render={({ field }) => (
                                    <FormItem className="space-y-0">
                                        <FormLabel className="flex cursor-pointer items-center gap-4 px-4 py-3 font-normal transition-colors hover:bg-neutral-50">
                                            <span className="flex min-w-0 flex-1 flex-col gap-1">
                                                {item.id === 'assess' && (
                                                    <VacademyAssessLogo className="-my-1 h-9 w-auto self-start" />
                                                )}
                                                {item.id === 'lms' && (
                                                    <VacademyLMSLogo className="-my-1 h-9 w-auto self-start" />
                                                )}
                                                {item.id === 'volt' && (
                                                    <VacademyVoltLogo className="h-7 self-start" />
                                                )}
                                                {item.id === 'vsmart' && (
                                                    <VacademyVSmartLogo className="h-7 self-start pt-0" />
                                                )}
                                                <span className="text-caption text-neutral-600">
                                                    {item.description}
                                                </span>
                                            </span>
                                            <FormControl>
                                                <Checkbox
                                                    checked={field.value}
                                                    onCheckedChange={field.onChange}
                                                />
                                            </FormControl>
                                        </FormLabel>
                                    </FormItem>
                                )}
                            />
                        ))}
                    </div>

                    <MyButton
                        type="submit"
                        scale="large"
                        className="h-10 w-full"
                        buttonType="primary"
                        layoutVariant="default"
                        onClick={() =>
                            navigate({
                                to: '/signup/onboarding',
                                search: {
                                    assess: form.getValues('items').assess ?? false,
                                    lms: form.getValues('items').lms ?? false,
                                    volt: form.getValues('items').volt ?? false,
                                    vsmart: form.getValues('items').vsmart ?? false,
                                },
                            })
                        }
                        disable={!form.formState.isValid}
                    >
                        {t('createFreeAccount')}
                    </MyButton>

                    <OrLine>{t('orContinueWith')}</OrLine>

                    <div className="flex flex-col gap-2.5">
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            scale="large"
                            className="h-10 w-full"
                            onClick={() =>
                                handleOAuthSignUp('google', {
                                    isSignup: true,
                                    assess: form.getValues('items.assess'),
                                    lms: form.getValues('items.lms'),
                                })
                            }
                            disabled={nothingPicked}
                        >
                            <GoogleIcon size={18} />
                            {t('continueWithGoogle')}
                        </MyButton>
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            scale="large"
                            className="h-10 w-full"
                            onClick={() =>
                                handleOAuthSignUp('github', {
                                    isSignup: true,
                                    assess: form.getValues('items.assess'),
                                    lms: form.getValues('items.lms'),
                                    volt: form.getValues('items.volt'),
                                    vsmart: form.getValues('items.vsmart'),
                                })
                            }
                            disabled={nothingPicked}
                        >
                            <GitHubIcon className="size-4" />
                            {t('continueWithGithub')}
                        </MyButton>
                    </div>

                    <p className="text-center text-body text-neutral-600">
                        {t('alreadyHaveAccount')}{' '}
                        <QuietLink onClick={() => navigate({ to: '/login' })}>
                            {t('login')}
                        </QuietLink>
                    </p>
                </form>
            </Form>
        </SignInFrame>
    );
}
