import { useNavigate, useRouter } from '@tanstack/react-router';
import { Helmet } from 'react-helmet';
import { MyButton } from '../design-system/button';
import { ErrorFeedbackDialog } from './error-feedback-dialog';
import { FullPageNotice } from './full-page-notice';

function RootNotFoundComponent() {
    const router = useRouter();
    const navigate = useNavigate();

    return (
        <FullPageNotice
            title="Page not found"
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
                        trigger={
                            <MyButton buttonType="secondary" className="w-full sm:w-auto">
                                Report issue
                            </MyButton>
                        }
                    />
                </>
            }
        >
            <Helmet>
                <title>Page Not Found (404)</title>
                <meta
                    name="description"
                    content="Page not found. We couldn't find the page you were looking for. Please check the URL or try searching."
                />
            </Helmet>
            <p>It may have been removed or renamed. Check the address, or go back.</p>
        </FullPageNotice>
    );
}

export default RootNotFoundComponent;
