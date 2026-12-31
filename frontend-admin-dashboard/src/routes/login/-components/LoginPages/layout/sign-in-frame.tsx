import { useEffect, type ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import useInstituteLogoStore from '@/components/common/layout-container/sidebar/institutelogo-global-zustand';
import { LanguageDropdown } from '@/components/common/localization/language-dropdown';
import { hostProduct, loginLogo } from '@/lib/product-host';
import { cn } from '@/lib/utils';
import { isNative } from '@/native/platform';
import { useTheme } from '@/providers/theme/theme-provider';
import { getCachedInstituteBranding, type DomainResolveResponse } from '@/services/domain-routing';
import { getSubdomain, HOLISTIC_SUBDOMAIN, VACADEMY_SUBDOMAIN } from '@/utils/subdomain';

type Branding = Partial<DomainResolveResponse> | null;

/**
 * Our own address (dash.vacademy.io, or a developer's machine): no institute owns it, so the page
 * carries our name. Any other address nobody answers for stays without one: it may be a client's.
 */
const isOwnAddress = () => {
    if (isNative()) return false;
    const host = window.location.hostname;
    if (host === 'localhost' || host === '127.0.0.1') return true;
    return getSubdomain() === VACADEMY_SUBDOMAIN && host.endsWith('.vacademy.io');
};

/** Whose door this is: a product's, an institute's, or ours. */
function useDoorSign(branding?: Branding) {
    const { instituteLogo, brandingDisplay } = useInstituteLogoStore();
    const cached = branding ?? getCachedInstituteBranding();
    const instituteName = cached?.instituteName ?? '';

    if (!instituteLogo && !instituteName && !hostProduct() && isOwnAddress()) {
        return { logo: '/vacademy-logo.svg', name: 'Vacademy', width: null, height: null };
    }
    const hideName = cached?.hideInstituteName ?? brandingDisplay.hideInstituteName;
    return {
        logo:
            loginLogo(instituteLogo) ||
            (getSubdomain() === HOLISTIC_SUBDOMAIN ? '/holistic-logo.svg' : ''),
        name: hideName === true ? '' : instituteName,
        // White Label logo width/height (px) win over the defaults, as in the sidebar.
        width: cached?.logoWidthPx ?? brandingDisplay.logoWidthPx,
        height: cached?.logoHeightPx ?? brandingDisplay.logoHeightPx,
    };
}

/**
 * On an institute's own address the page wears its colour before anybody has signed in: the
 * address already says whose door this is. Says whether this is such a door: the shared address
 * keeps the house panel, whoever used this browser last.
 */
function useDoorColour(branding?: Branding): boolean {
    const { setPrimaryColor } = useTheme();
    const door = branding ?? getCachedInstituteBranding();
    // The same pair the start-up reads (src/index.tsx): older address rows carry only `theme`.
    const code = door?.instituteThemeCode ?? door?.theme;
    useEffect(() => {
        if (code) setPrimaryColor(code);
    }, [code, setPrimaryColor]);
    return Boolean(code);
}

/** The house mark at poster size: three strokes rising from the edge, in the institute's colour. */
const Poster = () => (
    <div
        aria-hidden
        className="absolute inset-y-0 end-0 -z-10 flex items-end gap-2 pe-5 motion-safe:duration-700 motion-safe:animate-in motion-safe:fade-in motion-safe:slide-in-from-bottom-10 lg:gap-6 lg:pe-14"
    >
        {['h-1/2 bg-white/10', 'h-5/6 bg-mark', 'h-2/3 bg-primary-300'].map((stroke) => (
            <span
                key={stroke}
                className={cn('w-4 translate-y-1/4 -skew-x-12 rounded-full lg:w-20', stroke)}
            />
        ))}
    </div>
);

interface SignInFrameProps {
    /** The page's one heading. Leave out when the form inside brings its own. */
    title?: ReactNode;
    subtitle?: ReactNode;
    /** The institute as this page knows it. Left out, the one kept from the last visit is used. */
    branding?: Branding;
    /** A few words under the name, or the marks of what somebody signs up for. */
    panel?: ReactNode;
    /** The language menu in the corner. */
    languages?: boolean;
    /** Room for more than one column of fields. */
    wide?: boolean;
    /** Quiet links at the foot of the page. */
    footer?: ReactNode;
    children: ReactNode;
}

/**
 * The frame of every page before the dashboard: signing in, a forgotten password, choosing an
 * institute, signing up. The institute's name on ink, one form on white; a phone gets the name as
 * a band on top.
 */
export function SignInFrame({
    title,
    subtitle,
    branding,
    panel,
    languages = false,
    wide = false,
    footer,
    children,
}: SignInFrameProps) {
    const { t } = useTranslation('loginFormContainer');
    const { logo, name, width, height } = useDoorSign(branding);
    const ownDoor = useDoorColour(branding);
    const ownSize = typeof width === 'number' || typeof height === 'number';

    return (
        <div className="min-h-screen-safe flex w-full flex-col bg-white lg:flex-row">
            <aside
                className={cn(
                    'relative isolate flex shrink-0 flex-col justify-center gap-4 overflow-hidden px-5 py-6 sm:px-8 lg:sticky lg:top-0 lg:h-screen lg:w-5/12 lg:justify-start lg:gap-8 lg:p-14',
                    ownDoor ? 'bg-brand-deep' : 'bg-neutral-900'
                )}
            >
                <Poster />
                <div className="flex flex-wrap items-center gap-3 lg:flex-col lg:items-start lg:gap-8">
                    {logo && (
                        <span className="flex max-w-full shrink-0 items-center justify-center rounded-lg bg-white p-2 lg:rounded-xl lg:p-4">
                            <img
                                src={logo}
                                alt={name || t('logoAlt')}
                                className={cn(
                                    'object-contain',
                                    ownSize
                                        ? 'max-w-full'
                                        : name
                                          ? 'h-14 max-w-44 lg:h-20 lg:max-w-56'
                                          : // The logo is the only name here, so it takes the room.
                                            'h-16 max-w-56 lg:h-28 lg:max-w-72'
                                )}
                                style={
                                    ownSize
                                        ? { width: width ?? undefined, height: height ?? undefined }
                                        : undefined
                                }
                            />
                        </span>
                    )}
                    {name && (
                        <p
                            className={cn(
                                // Beside a small logo, under a wide one; always clear of the strokes.
                                'min-w-48 max-w-md flex-1 text-balance pe-16 text-title text-white lg:flex-none lg:pe-0',
                                name.length > 26 ? 'lg:text-h1' : 'lg:text-display'
                            )}
                        >
                            {name}
                        </p>
                    )}
                </div>
                {panel}
            </aside>

            <main className="relative flex min-w-0 flex-1 flex-col">
                {languages && (
                    <LanguageDropdown className="self-end px-5 pt-4 lg:absolute lg:end-0 lg:top-1" />
                )}
                <div
                    className={cn(
                        'flex flex-1 flex-col px-5 pb-10 sm:px-8 lg:justify-center lg:py-10',
                        languages ? 'pt-4' : 'pt-8 sm:pt-12'
                    )}
                >
                    <div
                        className={cn(
                            'mx-auto flex w-full flex-col gap-6',
                            wide ? 'max-w-2xl' : 'max-w-sm'
                        )}
                    >
                        {title && (
                            <header className="flex flex-col gap-1">
                                <h1 className="text-balance text-h1 text-neutral-900">{title}</h1>
                                {subtitle && (
                                    <p className="text-body text-neutral-600">{subtitle}</p>
                                )}
                            </header>
                        )}
                        {children}
                    </div>
                </div>
                {footer && (
                    <footer className="flex flex-wrap items-center justify-center gap-x-5 gap-y-1 px-5 pb-6 text-caption text-neutral-600">
                        {footer}
                    </footer>
                )}
            </main>
        </div>
    );
}
