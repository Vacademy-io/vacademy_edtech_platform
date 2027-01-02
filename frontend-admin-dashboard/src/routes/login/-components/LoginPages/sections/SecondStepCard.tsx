/**
 * The second sign-in step in a centred card, for full-page sign-in screens. Here support sign-in
 * is offered when the server offers it. The bare form does not bring that screen along, so a page
 * with a size budget (the classroom phone page) stays as small as before.
 */
import { SecondStepForm, type SecondStepFormProps } from './SecondStepForm';
import { SUPPORT_SIGN_IN_SCREEN } from './SupportSignInForm';

export function SecondStepCard(props: SecondStepFormProps) {
    return (
        <div className="flex min-h-screen w-full items-center justify-center bg-neutral-50 px-4 py-6">
            <div className="w-full max-w-md rounded-xl border border-neutral-200 bg-white p-6 sm:p-8">
                <SecondStepForm supportForm={SUPPORT_SIGN_IN_SCREEN} {...props} />
            </div>
        </div>
    );
}
