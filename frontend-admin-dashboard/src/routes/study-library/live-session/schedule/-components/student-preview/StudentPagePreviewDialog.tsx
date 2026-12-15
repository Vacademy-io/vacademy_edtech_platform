import { useEffect, useMemo, useRef, useState } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { DeviceMobile, Desktop } from '@phosphor-icons/react';
import { MyDialog } from '@/components/design-system/dialog';
import { MyButton } from '@/components/design-system/button';
import { cn } from '@/lib/utils';
import { getPublicUrl } from '@/services/upload_file';
import { useInstituteDetailsStore } from '@/stores/students/students-list/useInstituteDetailsStore';
import { useLiveSessionSettings } from '@/hooks/useLiveSessionSettings';
import { PUBLIC_PAGE_TEMPLATE_IDS } from '@/services/live-session-settings';
import { getSessionBySessionId } from '../../../-services/utils';
import {
    buildStudentPageHtml,
    choiceFromSettings,
    type PreviewChoice,
    type PreviewField,
    type PreviewSessionData,
} from './student-page-html';

const DESKTOP_WIDTH = 1280;
const PHONE_WIDTH = 390;
const PHONE_HEIGHT = 780;
const STAGE_HEIGHT_DESKTOP = 560;
const STAGE_HEIGHT_PHONE = 640;
/** The standard page is offered first so an admin can compare a template against what students see today. */
const DEFAULT_KEY = 'default';

interface StudentPagePreviewDialogProps {
    open: boolean;
    onOpenChange: (open: boolean) => void;
    /** The class being created: it already exists as a draft, so its real details can be read back. */
    sessionId: string;
    /** The registration fields as configured in the wizard right now. */
    fields: PreviewField[];
    /** Typed in earlier steps, used until the saved class can be read. */
    fallback?: { title?: string; subject?: string; description?: string; startIso?: string };
    payment?: { enabled: boolean; price?: string; currency?: string };
}

const formatPrice = (price?: string, currency?: string): string => {
    const amount = Number(price);
    if (!price || Number.isNaN(amount)) return '';
    try {
        return new Intl.NumberFormat(undefined, {
            style: 'currency',
            currency: currency || 'INR',
            maximumFractionDigits: 2,
        }).format(amount);
    } catch {
        return `${currency ?? ''} ${price}`.trim();
    }
};

/**
 * The whole student-end page for this public class, as students will see it: the institute's chosen template (or
 * the standard page), the class's own title, description and images, and the registration form built from the
 * fields configured in the wizard. The admin can switch templates here to compare; changing the institute's
 * template itself is done in Settings > Live Session.
 */
export function StudentPagePreviewDialog({
    open,
    onOpenChange,
    sessionId,
    fields,
    fallback,
    payment,
}: StudentPagePreviewDialogProps) {
    const { t } = useTranslation('settingsLiveSession');
    const { settings } = useLiveSessionSettings();
    const { instituteDetails } = useInstituteDetailsStore();
    const instituteInfo = instituteDetails as
        | { institute_name?: string; institute_logo_file_id?: string; institute_theme_code?: string }
        | null
        | undefined;

    const institutePage = settings.publicPage;
    const initialKey = useMemo(() => {
        const choice = choiceFromSettings(institutePage);
        return choice.kind === 'builtin' ? choice.templateId : choice.kind === 'default' ? DEFAULT_KEY : 'institute';
    }, [institutePage]);
    const [selected, setSelected] = useState<string>(initialKey);
    useEffect(() => {
        if (open) setSelected(initialKey);
    }, [open, initialKey]);
    const [device, setDevice] = useState<'desktop' | 'phone'>('desktop');

    const { data: saved } = useQuery({
        queryKey: ['student-page-preview-session', sessionId],
        queryFn: () => getSessionBySessionId(sessionId),
        enabled: open && !!sessionId,
        staleTime: 0,
    });
    const schedule = saved?.schedule;
    const coverId: string | undefined = schedule?.cover_file_id ?? undefined;
    const thumbnailId: string | undefined = schedule?.thumbnail_file_id ?? undefined;
    const logoId = instituteInfo?.institute_logo_file_id;
    const { data: coverUrl } = useQuery({
        queryKey: ['student-page-preview-file', coverId],
        queryFn: () => getPublicUrl(coverId),
        enabled: open && !!coverId,
    });
    const { data: thumbnailUrl } = useQuery({
        queryKey: ['student-page-preview-file', thumbnailId],
        queryFn: () => getPublicUrl(thumbnailId),
        enabled: open && !!thumbnailId,
    });
    const { data: logoUrl } = useQuery({
        queryKey: ['student-page-preview-file', logoId],
        queryFn: () => getPublicUrl(logoId),
        enabled: open && !!logoId,
    });

    const session: PreviewSessionData = {
        title: schedule?.title ?? fallback?.title,
        subject: schedule?.subject ?? fallback?.subject ?? undefined,
        descriptionHtml: schedule?.description_html ?? fallback?.description ?? undefined,
        startIso: schedule?.start_time ?? fallback?.startIso,
        coverUrl: coverUrl || undefined,
        thumbnailUrl: thumbnailUrl || undefined,
        instituteName: instituteInfo?.institute_name,
        instituteLogoUrl: logoUrl || undefined,
        price: payment?.enabled ? formatPrice(payment.price, payment.currency) : '',
    };

    const choice: PreviewChoice =
        selected === DEFAULT_KEY
            ? { kind: 'default' }
            : selected === 'institute'
              ? choiceFromSettings(institutePage)
              : { kind: 'builtin', templateId: selected };

    const srcDoc = useMemo(
        () =>
            buildStudentPageHtml({
                choice,
                session,
                fields,
                primaryColor: instituteInfo?.institute_theme_code,
                labels: institutePage?.labels,
            }),
        // eslint-disable-next-line react-hooks/exhaustive-deps
        [selected, JSON.stringify(session), JSON.stringify(fields), instituteInfo?.institute_theme_code, institutePage]
    );

    // The frame is drawn at the student's real width and scaled down to fit this dialog.
    const stageRef = useRef<HTMLDivElement>(null);
    const [stageWidth, setStageWidth] = useState(0);
    useEffect(() => {
        const el = stageRef.current;
        if (!el) return;
        const update = () => setStageWidth(el.clientWidth);
        update();
        const observer = new ResizeObserver(update);
        observer.observe(el);
        return () => observer.disconnect();
    }, [open]);
    const frameWidth = device === 'desktop' ? DESKTOP_WIDTH : PHONE_WIDTH;
    const scale = stageWidth ? Math.min(1, stageWidth / frameWidth) : 1;
    const frameHeight = device === 'desktop' ? Math.round(STAGE_HEIGHT_DESKTOP / scale) : PHONE_HEIGHT;

    const options: { key: string; label: string }[] = [
        { key: DEFAULT_KEY, label: 'Standard page' },
        ...PUBLIC_PAGE_TEMPLATE_IDS.map((id) => ({ key: id, label: t(`publicPage.templates.${id}.name`) })),
    ];
    if (institutePage?.mode === 'custom' || institutePage?.mode === 'site') {
        options.push({ key: 'institute', label: 'Your institute page' });
    }

    return (
        <MyDialog
            heading="Student page preview"
            open={open}
            onOpenChange={onOpenChange}
            dialogWidth="w-full max-w-5xl"
        >
            <div className="flex flex-col gap-4">
                <p className="text-body text-neutral-600">
                    This is how students will see this public class: the images, description, time and registration
                    form. Switch the template to compare. To change the template for all public classes, go to
                    Settings &gt; Live Session &gt; General.
                </p>

                <div className="flex flex-wrap gap-2" role="group" aria-label="Template">
                    {options.map((o) => (
                        <MyButton
                            key={o.key}
                            type="button"
                            scale="small"
                            buttonType={selected === o.key ? 'primary' : 'secondary'}
                            onClick={() => setSelected(o.key)}
                        >
                            {o.label}
                            {o.key === initialKey ? ' (current)' : ''}
                        </MyButton>
                    ))}
                </div>

                <div className="flex gap-2">
                    <MyButton
                        type="button"
                        scale="small"
                        buttonType={device === 'desktop' ? 'primary' : 'secondary'}
                        onClick={() => setDevice('desktop')}
                    >
                        <Desktop size={16} /> Computer
                    </MyButton>
                    <MyButton
                        type="button"
                        scale="small"
                        buttonType={device === 'phone' ? 'primary' : 'secondary'}
                        onClick={() => setDevice('phone')}
                    >
                        <DeviceMobile size={16} /> Phone
                    </MyButton>
                </div>

                <div
                    ref={stageRef}
                    className={cn(
                        'flex w-full justify-center overflow-hidden rounded-lg border border-neutral-200 bg-neutral-50',
                        device === 'phone' && 'py-2'
                    )}
                    // Dynamic: the window shows a fixed number of pixels of the page, whatever the device.
                    style={{ height: device === 'desktop' ? STAGE_HEIGHT_DESKTOP : STAGE_HEIGHT_PHONE }}
                >
                    {/* Dynamic: drawn at the student's real width, then scaled to fit this window. */}
                    <iframe
                        title="Student page preview"
                        // No scripts, no navigation: it is a picture of the page, nothing on it can be submitted.
                        sandbox=""
                        srcDoc={srcDoc}
                        className="origin-top border-0 bg-white"
                        style={{
                            width: frameWidth,
                            height: frameHeight,
                            transform: `scale(${device === 'desktop' ? scale : Math.min(scale, 0.8)})`,
                        }}
                    />
                </div>
            </div>
        </MyDialog>
    );
}
