import { useNavigate } from '@tanstack/react-router';
import { ArrowsClockwise } from '@phosphor-icons/react';
import { MyButton } from '../design-system/button';
import { ErrorFeedbackDialog } from './error-feedback-dialog';
import { FullPageNotice } from './full-page-notice';

/**
 * Shown when a request the page needs got no answer (classifyError → 'network'). It is not a
 * maintenance page: the server may be up and the user's connection, a proxy or a timeout at fault,
 * so the copy must not claim the platform is being upgraded.
 */
export function NetworkErrorPage() {
    const navigate = useNavigate();
    return (
        <FullPageNotice
            title="We couldn't reach the server"
            tone="warning"
            actions={
                <>
                    <MyButton className="w-full sm:w-auto" onClick={() => window.location.reload()}>
                        <ArrowsClockwise size={16} />
                        Try again
                    </MyButton>
                    <MyButton
                        buttonType="secondary"
                        className="w-full sm:w-auto"
                        onClick={() => navigate({ to: '/dashboard' })}
                    >
                        Go to dashboard
                    </MyButton>
                    <ErrorFeedbackDialog
                        trigger={
                            <MyButton buttonType="secondary" className="w-full sm:w-auto">
                                Report issue
                            </MyButton>
                        }
                    />
                </>
            }
        >
            <p>
                This is usually a short network issue. Check your internet connection and try again.
                If it keeps happening, report the issue so we can look into it.
            </p>
        </FullPageNotice>
    );
}
