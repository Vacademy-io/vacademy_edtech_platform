import { createLazyFileRoute } from '@tanstack/react-router';
import { SurveyBuilderPage } from '../-components/survey-builder-page';

export const Route = createLazyFileRoute('/surveys/new/')({
    component: () => <SurveyBuilderPage />,
});
