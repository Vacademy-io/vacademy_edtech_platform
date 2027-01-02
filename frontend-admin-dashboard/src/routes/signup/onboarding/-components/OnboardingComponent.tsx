import { Steps } from '@/components/design-system/steps';
import { VacademyAssessLogo, VacademyLMSLogo } from '@/svgs';
import { useState } from 'react';
import { useTranslation } from 'react-i18next';
import { SignInFrame } from '@/routes/login/-components/LoginPages/layout/sign-in-frame';
import { OnboardingSteps } from './OnboardingSteps';
import { Route } from '..';
import VacademyVoltLogo from '@/components/core/volt-logo';
import VacademyVSmartLogo from '@/components/core/vsmart-logo';
// import { handleOAuthCallback } from '@/hooks/signup/oauth-signup'; // ✅ Make sure this path is correct
// import { toast } from 'sonner';

export function OnboardingComponent() {
    const { t } = useTranslation('signupOnboardingComponent');
    const searchParams = Route.useSearch();
    const steps = [
        t('steps.organizationSetup'),
        t('steps.organizationTheme'),
        t('steps.addYourDetails'),
    ];
    const [currentStep, setCurrentStep] = useState(0);
    const [completedSteps, setCompletedSteps] = useState([false, false]);

    const completeCurrentStep = () => {
        setCompletedSteps((prev) => {
            const updated = [...prev];
            updated[currentStep] = true;
            return updated;
        });
        if (currentStep < steps.length - 1) {
            setCurrentStep((prev) => prev + 1);
        }
    };

    const goToStep = (index: number) => {
        if (index <= currentStep || completedSteps[index - 1]) {
            setCurrentStep(index);
        }
    };

    // // ✅ OAuth Callback & OTP Verification Handling
    // useEffect(() => {
    //     const checkOAuth = async () => {
    //         const result = await handleOAuthCallback();

    //         if (result?.success) {
    //             console.log('✅ OAuth Verified:', result.signupData);
    //             // Optional: store result.signupData in global state
    //         } else if (result?.reason === 'unverified_email') {
    //             console.warn('⚠️ OTP modal was closed without verification.');
    //             toast.warning('Email verification required to continue.');
    //             // Optional: redirect or halt progress
    //         } else {
    //             console.error('❌ OAuth Callback Failed or Skipped.');

    //         }
    //     };

    //     checkOAuth();
    // }, []);

    const marks = [
        searchParams.assess && <VacademyAssessLogo key="assess" className="-me-10 h-8 w-auto" />,
        searchParams.lms && <VacademyLMSLogo key="lms" className="-me-12 h-8 w-auto" />,
        searchParams.volt && <VacademyVoltLogo key="volt" className="h-8" />,
        searchParams.vsmart && <VacademyVSmartLogo key="vsmart" className="h-8 pt-0" />,
    ].filter(Boolean);

    return (
        <SignInFrame
            wide={currentStep === 1}
            panel={
                marks.length > 0 && (
                    <div className="flex flex-wrap gap-2 lg:max-w-xs">
                        {marks.map((mark, index) => (
                            <span
                                key={index}
                                className="overflow-hidden rounded-md bg-white px-2.5 py-1"
                            >
                                {mark}
                            </span>
                        ))}
                    </div>
                )
            }
        >
            <Steps
                label={t('fastTrackTagline')}
                steps={steps.map((label, index) => ({
                    key: String(index),
                    label,
                    state:
                        index === currentStep ? 'current' : completedSteps[index] ? 'done' : 'todo',
                    onSelect:
                        index <= currentStep || completedSteps[index - 1]
                            ? () => goToStep(index)
                            : undefined,
                }))}
            />
            <OnboardingSteps
                currentStep={currentStep}
                handleCompleteCurrentStep={completeCurrentStep}
                completedSteps={completedSteps}
            />
        </SignInFrame>
    );
}
