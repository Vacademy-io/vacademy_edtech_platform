import { useTranslation } from 'react-i18next';
import { MapTrifold } from '@phosphor-icons/react';
import { useSitePlans } from '../../-hooks/use-site-plans';

/** Canvas stand-in for a Plot Layout section; the live preview draws the real map. */
export const SitePlanPreview = ({ props }: { props: Record<string, any> }) => {
    const { t } = useTranslation('sitePlans');
    const { data: plans } = useSitePlans();
    const plan = plans?.find((p) => p.id === props.planId);
    return (
        <div className="p-6">
            {props.headerText && <h2 className="text-h3 font-semibold">{props.headerText}</h2>}
            {props.subheading && <p className="mt-1 text-body text-neutral-600">{props.subheading}</p>}
            <div className="mt-4 flex flex-col items-center gap-2 rounded-lg border border-dashed border-neutral-300 bg-neutral-50 p-8 text-neutral-600">
                <MapTrifold className="size-8" />
                <span className="text-body">{plan?.name ?? t('editor.choose')}</span>
            </div>
        </div>
    );
};
