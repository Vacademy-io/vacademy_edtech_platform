import { StudentSyllabusPanel } from './StudentSyllabusPanel';

interface Props {
    userId: string;
    packageSessionIds: string[];
}

/** Student profile › Syllabus: the student's status and catch-up list in each of their batches. */
export function StudentSyllabusTab({ userId, packageSessionIds }: Props) {
    const ids = [...new Set(packageSessionIds.filter(Boolean))];
    if (ids.length === 0) {
        return (
            <p className="rounded-md border border-dashed border-neutral-300 p-4 text-body text-neutral-500">
                This student is not in a batch.
            </p>
        );
    }
    return (
        <div className="space-y-6 p-1">
            {ids.map((ps) => (
                <section key={ps} className="rounded-md border border-neutral-200 p-4">
                    <StudentSyllabusPanel
                        packageSessionId={ps}
                        userId={userId}
                        showBatch={ids.length > 1}
                        quietIfUnplanned
                    />
                </section>
            ))}
        </div>
    );
}
