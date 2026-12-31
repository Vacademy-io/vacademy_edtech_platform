import { Component, ErrorInfo, ReactNode, useEffect, useState } from 'react';
import * as Sentry from '@sentry/react';
import { useTranslation } from 'react-i18next';
import { MyButton } from '@/components/design-system/button';
import { EmptyState } from '@/components/design-system/empty-state';
import { DevErrorDetails } from './full-page-notice';
import { useTheme } from '@/providers/theme/theme-provider';
import { getCachedInstituteBranding, getPublicUrl } from '@/services/domain-routing';
import { isVacademyOwnedDomain } from '@/utils/subdomain';

interface Props {
    children: ReactNode;
}

interface State {
    hasError: boolean;
    error: Error | null;
}

/** Where a part of the page stood that broke. The rest of the page goes on working. */
const PartBroke = ({ error, onRetry }: { error: Error | null; onRetry: () => void }) => {
    const { t } = useTranslation('designSystem');
    return (
        <EmptyState
            tone="danger"
            title={t('error.brokeTitle')}
            description={t('error.brokeBody')}
            action={
                <>
                    <MyButton onClick={onRetry}>{t('error.retry')}</MyButton>
                    <MyButton buttonType="secondary" onClick={() => window.location.reload()}>
                        {t('error.reload')}
                    </MyButton>
                </>
            }
        >
            <DevErrorDetails error={error?.stack} />
        </EmptyState>
    );
};

export class ErrorBoundary extends Component<Props, State> {
    public state: State = {
        hasError: false,
        error: null,
    };

    public static getDerivedStateFromError(error: Error): State {
        return { hasError: true, error };
    }

    public componentDidCatch(error: Error, errorInfo: ErrorInfo) {
        console.error('ErrorBoundary caught an error:', error, errorInfo);
        Sentry.captureException(error, {
            tags: { boundary: 'ErrorBoundary' },
            extra: { componentStack: errorInfo.componentStack },
        });
    }

    private handleReset = () => {
        this.setState({ hasError: false, error: null });
    };

    public render() {
        if (this.state.hasError) {
            return <PartBroke error={this.state.error} onRetry={this.handleReset} />;
        }

        return this.props.children;
    }
}

// Vacademy mark — shown as a branding fallback ONLY on Vacademy-owned domains
// (see isVacademyOwnedDomain). Never rendered on a white-labelled domain.
const VacademyLogoSVG = ({ className = '' }: { className?: string }) => (
    <svg className={className} viewBox="0 0 512 512" fill="none" xmlns="http://www.w3.org/2000/svg">
        <rect
            x="258.938"
            y="427.189"
            width="104.187"
            height="348.192"
            rx="52.0933"
            transform="rotate(-143.162 258.938 427.189)"
            fill="#ED7424" // design-lint-ignore: fixed Vacademy brand mark color
            stroke="#ED7424" // design-lint-ignore: fixed Vacademy brand mark color
        />
        <rect
            x="-0.163552"
            y="0.687932"
            width="104.187"
            height="186.707"
            rx="52.0933"
            transform="matrix(0.851484 -0.52438 -0.52438 -0.851484 142.718 299.424)"
            fill="#ED7424" // design-lint-ignore: fixed Vacademy brand mark color
            stroke="#ED7424" // design-lint-ignore: fixed Vacademy brand mark color
        />
    </svg>
);

// Logo Component (institute logo; Vacademy mark only on Vacademy-owned domains)
const Logo = ({ className = '' }: { className?: string }) => {
    const [logoUrl, setLogoUrl] = useState<string | null>(null);
    const [logoLoaded, setLogoLoaded] = useState(false);
    const [isResolving, setIsResolving] = useState(true);

    useEffect(() => {
        const loadLogo = async () => {
            const cachedBranding = getCachedInstituteBranding();

            // First try the already resolved URL
            if (cachedBranding?.instituteLogoUrl) {
                setLogoUrl(cachedBranding.instituteLogoUrl);
                setIsResolving(false);
                return;
            }

            // If no URL but we have a fileId, resolve it
            if (cachedBranding?.instituteLogoFileId) {
                const resolvedUrl = await getPublicUrl(cachedBranding.instituteLogoFileId);
                if (resolvedUrl) {
                    setLogoUrl(resolvedUrl);
                    setIsResolving(false);
                    return;
                }
            }

            // No logo available, show fallback
            setIsResolving(false);
            setLogoLoaded(true);
        };

        loadLogo();
    }, []);

    // Still resolving the logo URL
    if (isResolving) {
        return <div className={className} />;
    }

    // We have a URL and it hasn't loaded yet
    if (logoUrl && !logoLoaded) {
        return (
            <img
                src={logoUrl}
                alt="Logo"
                className={className}
                onLoad={() => setLogoLoaded(true)}
                onError={() => {
                    setLogoUrl(null);
                    setLogoLoaded(true);
                }}
            />
        );
    }

    // Logo loaded successfully
    if (logoUrl && logoLoaded) {
        return <img src={logoUrl} alt="Logo" className={className} />;
    }

    // No institute logo in the branding cache. Vacademy-owned domains fall back
    // to the Vacademy mark; white-labelled domains must never show it, so they
    // get a brand-neutral placeholder (the progress bar still indicates loading).
    return isVacademyOwnedDomain() ? (
        <VacademyLogoSVG className={className} />
    ) : (
        <div className={className} />
    );
};

// Main dashboard loader component
export const DashboardLoader = ({
    height = '',
    fullscreen = false,
}: {
    height?: string;
    size?: number;
    fullscreen?: boolean;
}) => {
    const { getPrimaryColorCode } = useTheme();
    const [loaderColor, setLoaderColor] = useState<string>(getPrimaryColorCode());
    const containerMinHeight = height || '100%';

    useEffect(() => {
        const cachedBranding = getCachedInstituteBranding();
        if (cachedBranding?.instituteThemeCode) {
            setLoaderColor(cachedBranding.instituteThemeCode);
        } else {
            setLoaderColor(getPrimaryColorCode());
        }
    }, [getPrimaryColorCode]);

    return (
        <div
            className={`${fullscreen ? 'fixed inset-0' : 'w-full'} flex items-center justify-center bg-background`}
            style={{ minHeight: containerMinHeight }}
        >
            <div className="flex flex-col items-center justify-center gap-4 px-4">
                {/* Logo */}
                <div className="relative">
                    <Logo className="size-16 object-contain sm:size-12 md:size-14" />
                </div>

                {/* Horizontal Progress Bar */}
                <div className="w-32 sm:w-40 md:w-48">
                    <div className="h-1 overflow-hidden rounded-full bg-slate-100">
                        <div
                            className="h-full rounded-full transition-all duration-300"
                            style={{
                                background: loaderColor,
                                animation: 'loading-progress 2s ease-in-out infinite',
                            }}
                        />
                    </div>
                </div>
            </div>

            {/* Animation Styles */}
            <style
                dangerouslySetInnerHTML={{
                    __html: `
                        @keyframes loading-progress {
                            0% {
                                width: 0%;
                                margin-left: 0%;
                            }
                            50% {
                                width: 70%;
                                margin-left: 15%;
                            }
                            100% {
                                width: 0%;
                                margin-left: 100%;
                            }
                        }
                    `,
                }}
            />
        </div>
    );
};
