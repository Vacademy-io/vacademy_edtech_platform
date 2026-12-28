import { useEffect, useState, type CSSProperties, type ReactNode } from 'react';
import { useTranslation } from 'react-i18next';
import { getPublicUrl } from '@/services/upload_file';
import type { LearnerStoriesInfo } from '../-services/year-review';

/** Three of the story's screens in the institute's look, with the closing message as typed. */
export function StoryPreview({
    learners,
    year,
    message,
}: {
    learners: LearnerStoriesInfo;
    year: number;
    message: string;
}) {
    const { t } = useTranslation('yearReview');
    const { theme, sample } = learners;
    const [logo, setLogo] = useState('');

    useEffect(() => {
        let current = true;
        if (theme.logo_file_id) {
            void getPublicUrl(theme.logo_file_id).then((address) => {
                if (current) setLogo(address || '');
            });
        }
        return () => {
            current = false;
        };
    }, [theme.logo_file_id]);

    // The institute's own colours, from its record.
    const main: CSSProperties = { backgroundColor: theme.bg, color: theme.fg };
    const other: CSSProperties = { backgroundColor: theme.alt, color: theme.alt_fg };

    return (
        <div>
            <div className="grid grid-cols-1 gap-4 sm:grid-cols-3">
                <Screen look={main}>
                    {logo ? (
                        <img
                            src={logo}
                            alt={theme.name}
                            className={`h-16 max-w-full self-start rounded-lg object-contain ${theme.logo_bare ? '' : 'bg-white p-1.5'}`}
                        />
                    ) : (
                        <span className="text-subtitle font-semibold">{theme.name}</span>
                    )}
                    <p className="mt-auto text-h2 font-semibold">
                        {t('preview.opening', { year: String(year) })}
                    </p>
                </Screen>
                {sample && (
                    <Screen look={other}>
                        <p className="mt-auto text-7xl font-semibold">{sample.days}</p>
                        <p className="mt-2 text-title font-semibold">
                            {t('preview.days', { context: sample.activity ?? undefined })}
                        </p>
                    </Screen>
                )}
                <Screen look={main}>
                    <p className="text-h2 font-semibold">
                        {t('preview.closing', { year: String(year + 1) })}
                    </p>
                    <p className="mt-2 whitespace-pre-line break-words text-body">
                        {message.trim() || t('preview.defaultMessage', { year: String(year) })}
                    </p>
                    <p className="mt-2 text-body font-semibold">
                        {t('preview.signature', { school: theme.name })}
                    </p>
                    {sample && <Dots months={sample.months} color={theme.dot} />}
                </Screen>
            </div>
            <p className="mt-3 text-caption text-neutral-500">{t('preview.note')}</p>
        </div>
    );
}

function Screen({ look, children }: { look: CSSProperties; children: ReactNode }) {
    return (
        <div className="flex min-h-80 flex-col overflow-hidden rounded-xl p-5" style={look}>
            {children}
        </div>
    );
}

function Dots({ months, color }: { months: number[]; color: string }) {
    return (
        <div className="mt-auto flex items-end justify-between pt-4" aria-hidden="true">
            {months.map((days, month) => (
                <div key={month} className="flex flex-col-reverse gap-0.5">
                    {Array.from({ length: days }, (_, day) => (
                        <span
                            key={day}
                            className="size-1 rounded-full"
                            style={{ backgroundColor: color }}
                        />
                    ))}
                </div>
            ))}
        </div>
    );
}
