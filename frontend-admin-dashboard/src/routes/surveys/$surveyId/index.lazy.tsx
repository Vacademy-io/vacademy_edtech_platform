import { createLazyFileRoute } from '@tanstack/react-router';
import { SurveyBuilderPage } from '../-components/survey-builder-page';

export const Route = createLazyFileRoute('/surveys/$surveyId/')({
    component: SurveyEditRoute,
});

function SurveyEditRoute() {
    const { surveyId } = Route.useParams();
    // Keyed so moving between two surveys starts a fresh draft.
    return <SurveyBuilderPage key={surveyId} surveyId={surveyId} />;
}
