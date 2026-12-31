import { createFileRoute } from '@tanstack/react-router';
import { useEffect, useState } from 'react';
import { handleLoginFlow } from '@/lib/auth/loginFlowHandler';
import {
    addressWithoutChallenge,
    challengeFromAddress,
    type SignInTokens,
} from '@/lib/auth/sign-in-step';
import { SignInFrame } from '../-components/LoginPages/layout/sign-in-frame';
import { SecondStepPage } from '../-components/LoginPages/sections/SecondStepPage';
import { Working } from '../-components/LoginPages/ui/sign-in-parts';
import { useNavigate } from '@tanstack/react-router';
import { toast } from 'sonner';
import { handleLoginOAuthCallback } from '@/hooks/login/oauth-login';
import { useTranslation } from 'react-i18next';

export const Route = createFileRoute('/login/oauth/redirect')({
    component: OAuthRedirectHandler,
});
function OAuthRedirectHandler() {
    const { t } = useTranslation('loginOauthRedirect');
    const navigate = useNavigate();
    // A social sign-in that needs the second step comes back with the challenge in the fragment
    // (no tokens). Read it once, then take it off the address.
    const [secondStep] = useState(() => {
        const found = challengeFromAddress(window.location);
        if (found) {
            window.history.replaceState(window.history.state, '', addressWithoutChallenge(window.location));
        }
        return found;
    });

    const finishSecondStep = async (tokens: SignInTokens) => {
        const result = await handleLoginFlow({
            loginMethod: 'oauth',
            accessToken: tokens.accessToken,
            refreshToken: tokens.refreshToken,
        });
        if (!result.success) {
            window.location.href = '/login?error=student_access_denied';
            return;
        }
        if (result.shouldShowInstituteSelection) {
            window.location.href = '/login?showInstituteSelection=true';
            return;
        }
        navigate({ to: result.redirectUrl || '/dashboard' });
    };

    useEffect(() => {
        if (secondStep) return;
                const processOAuth = async () => {
            try {
                const result = await handleLoginOAuthCallback();

            if (result.success) {
                // Check if we need to redirect to institute selection
                const urlParams = new URLSearchParams(window.location.search);
                const error = urlParams.get('error');

                if (error === 'student_access_denied') {
                    window.location.href = '/login?error=student_access_denied';
                    return;
                }

                // Check if result indicates institute selection is needed
                if (result.shouldShowInstituteSelection) {
                    // Use window.location.href to ensure navigation happens
                    window.location.href = '/login?showInstituteSelection=true';
                    return;
                }

                // Use the redirect URL from the result or default to dashboard
                const redirectUrl = result.redirectUrl || '/dashboard';
                navigate({ to: redirectUrl });
                return;
            } else {
                toast.error(t('oauthFailed'));
                navigate({ to: '/login' });
            }
            } catch (error) {
                toast.error(t('oauthProcessingFailed'));
                navigate({ to: '/login' });
            }
        };

        processOAuth();
    }, [navigate, secondStep]);

    if (secondStep) {
        return (
            <SecondStepPage
                challenge={secondStep}
                onSignedIn={finishSecondStep}
                onBack={() => navigate({ to: '/login' })}
            />
        );
    }

    return (
        <SignInFrame>
            <p
                role="status"
                className="flex items-center justify-center gap-2 text-body text-neutral-600"
            >
                <Working>{t('handlingOauthRedirect')}</Working>
            </p>
        </SignInFrame>
    );
}
