import { Link } from '@tanstack/react-router';
import { ArrowsClockwise, CloudSlash, WifiSlash } from '@phosphor-icons/react';
import { MyButton } from '../design-system/button';
import { ErrorFeedbackDialog } from './error-feedback-dialog';

/**
 * Shown when a request the page needs got no answer (classifyError → 'network'). It is not a
 * maintenance page: the server may be up and the user's connection, a proxy or a timeout at fault,
 * so the copy must not claim the platform is being upgraded.
 */
export function NetworkErrorPage() {
    return (
        <div className="flex h-screen w-full flex-col items-center justify-center overflow-y-auto bg-neutral-50 px-4 py-12 sm:px-6 lg:px-8">
            <div className="mx-auto w-full max-w-md text-center">
                <div className="mb-8 flex justify-center">
                    <div className="relative">
                        <div className="flex h-24 w-24 items-center justify-center rounded-lg border-4 border-white bg-warning-100 shadow-sm">
                            <CloudSlash size={48} className="text-warning-600" aria-hidden="true" />
                        </div>
                        <div className="absolute -bottom-2 -right-2 flex h-10 w-10 items-center justify-center rounded-full border border-neutral-100 bg-white shadow-md">
                            <WifiSlash size={20} className="text-neutral-600" aria-hidden="true" />
                        </div>
                    </div>
                </div>

                <p className="text-sm font-semibold uppercase tracking-wide text-warning-600">
                    Connection problem
                </p>
                <h1 className="mt-2 text-3xl font-bold tracking-tight text-neutral-900 sm:text-4xl">
                    We couldn&apos;t reach the server
                </h1>
                <p className="mx-auto mt-4 max-w-md text-base text-neutral-500">
                    This is usually a short network issue. Check your internet connection and try
                    again. If it keeps happening, report the issue so we can look into it.
                </p>

                <div className="mt-8 flex flex-col justify-center gap-3 sm:flex-row">
                    <MyButton className="w-full sm:w-auto" onClick={() => window.location.reload()}>
                        <ArrowsClockwise size={16} className="mr-2" />
                        Try Again
                    </MyButton>
                    <MyButton buttonType="secondary" asChild className="w-full sm:w-auto">
                        <Link to="/dashboard">Return Home</Link>
                    </MyButton>
                    <ErrorFeedbackDialog
                        trigger={
                            <MyButton buttonType="secondary" className="w-full sm:w-auto">
                                Report Issue
                            </MyButton>
                        }
                    />
                </div>
            </div>
        </div>
    );
}
