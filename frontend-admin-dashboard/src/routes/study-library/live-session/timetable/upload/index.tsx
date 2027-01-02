import { useEffect } from 'react';
import { createFileRoute } from '@tanstack/react-router';
import { Helmet } from 'react-helmet';
import { useTranslation } from 'react-i18next';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { TimetableUpload } from '../../-components/classes/upload/TimetableUpload';

export const Route = createFileRoute('/study-library/live-session/timetable/upload/')({
    component: RouteComponent,
});

function RouteComponent() {
    const { t } = useTranslation('timetableUpload');
    const { setNavHeading } = useNavHeadingStore();
    const title = t('title');
    useEffect(() => {
        setNavHeading(title);
    }, [setNavHeading, title]);
    return (
        <LayoutContainer>
            <Helmet>
                <title>{title}</title>
            </Helmet>
            <TimetableUpload title={title} />
        </LayoutContainer>
    );
}
