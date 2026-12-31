import { useEffect } from 'react';
import { createFileRoute } from '@tanstack/react-router';
import { Helmet } from 'react-helmet';
import { useTranslation } from 'react-i18next';
import { LayoutContainer } from '@/components/common/layout-container/layout-container';
import { useNavHeadingStore } from '@/stores/layout-container/useNavHeadingStore';
import { ClassPlanner } from '../../-components/classes/planner/ClassPlanner';

export const Route = createFileRoute('/study-library/live-session/timetable/planner/')({
    component: RouteComponent,
});

function RouteComponent() {
    const { t } = useTranslation('classPlanner');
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
            <ClassPlanner title={title} />
        </LayoutContainer>
    );
}
