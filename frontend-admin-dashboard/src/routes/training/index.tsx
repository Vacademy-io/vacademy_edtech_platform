import { createFileRoute } from '@tanstack/react-router';
import { PublicTrainingPage } from './-components/PublicTrainingPage';

// Public, shareable: anyone verifies an email with a code, then sees every training video.
// The pass it gets only reads the video list; it never signs anyone in.
export const Route = createFileRoute('/training/')({
    component: PublicTrainingPage,
});
