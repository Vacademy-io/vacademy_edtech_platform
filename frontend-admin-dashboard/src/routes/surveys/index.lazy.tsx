import { createLazyFileRoute } from '@tanstack/react-router';
import { SurveyListPage } from './-components/survey-list-page';

export const Route = createLazyFileRoute('/surveys/')({
    component: SurveyListPage,
});
