import { useNavigate, useRouter } from '@tanstack/react-router';
import { Helmet } from 'react-helmet';
import { useEffect, useState } from 'react';
import * as Sentry from '@sentry/react';
import { SignOut } from '@phosphor-icons/react';
import { MyButton } from '../design-system/button';
import { removeCookiesAndLogout } from '@/lib/auth/sessionUtility';
import { ErrorFeedbackDialog } from './error-feedback-dialog';
import { DevErrorDetails, FullPageNotice } from './full-page-notice';

interface Props {
    error?: unknown;
}

export function GenericErrorPage({ error }: Props) {
    const router = useRouter();
    const navigate = useNavigate();
    const [eventId, setEventId] = useState<string | undefined>(undefined);

    useEffect(() => {
        if (error && import.meta.env.VITE_ENABLE_SENTRY === 'true') {
            const id = Sentry.captureException(error);
            setEventId(id);
        }
    }, [error]);

    return (
        <FullPageNotice
            title="Something went wrong"
            tone="danger"
            actions={
                <>
                    <MyButton
                        className="w-full sm:w-auto"
                        onClick={() => navigate({ to: '/dashboard' })}
                    >
                        Go to dashboard
                    </MyButton>
                    <MyButton
                        buttonType="secondary"
                        className="w-full sm:w-auto"
                        onClick={() => router.history.back()}
                    >
                        Go back
                    </MyButton>
                    <ErrorFeedbackDialog
                        error={error as Error}
                        eventId={eventId}
                        trigger={
                            <MyButton buttonType="secondary" className="w-full sm:w-auto">
                                Report issue
                            </MyButton>
                        }
                    />
                </>
            }
            foot={
                <MyButton
                    buttonType="text"
                    onClick={() => {
                        removeCookiesAndLogout();
                        navigate({ to: '/login' });
                    }}
                >
                    <SignOut size={16} />
                    Sign out
                </MyButton>
            }
        >
            <Helmet>
                <title>Something went wrong</title>
            </Helmet>
            <p>
                This page could not be shown, and the error has been logged for our team. Refresh the
                page. If it happens again, sign out and sign back in.
            </p>
            <DevErrorDetails error={error} />
        </FullPageNotice>
    );
}
