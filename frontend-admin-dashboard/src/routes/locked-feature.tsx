import { createFileRoute, useNavigate } from '@tanstack/react-router';
import { EmptyState } from '@/components/design-system/empty-state';
import { MyButton } from '@/components/design-system/button';

export const Route = createFileRoute('/locked-feature')({
    component: LockedFeaturePage,
    validateSearch: (search: Record<string, unknown>) => ({
        feature: (search.feature as string) || 'Unknown Feature',
    }),
});

function LockedFeaturePage() {
    const { feature } = Route.useSearch();
    const navigate = useNavigate();

    return (
        <div className="flex size-full flex-col items-center justify-center bg-muted/10 p-4">
            <EmptyState
                title="Feature Locked"
                description={
                    <>
                        The <strong>{feature}</strong> feature is currently locked for your account.
                        Please contact your administrator to request access to this feature.
                    </>
                }
                action={
                    <MyButton type="button" onClick={() => navigate({ to: '/dashboard' })}>
                        Go to Dashboard
                    </MyButton>
                }
            />
        </div>
    );
}
