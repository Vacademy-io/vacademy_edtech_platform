import { createLazyFileRoute } from '@tanstack/react-router';
import { SurveyResultsPage } from '../../-components/survey-results-page';

export const Route = createLazyFileRoute('/surveys/$surveyId/results/')({
    component: SurveyResultsRoute,
});

function SurveyResultsRoute() {
    const { surveyId } = Route.useParams();
    return <SurveyResultsPage key={surveyId} surveyId={surveyId} />;
}
