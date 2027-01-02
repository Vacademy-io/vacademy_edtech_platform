/**
 * The second sign-in step on the sign-in page itself: the same frame, and support sign-in when the
 * server offers it. SecondStepCard is the same form in a card, for a product with its own look.
 */
import { SignInFrame } from '../layout/sign-in-frame';
import { SecondStepForm, type SecondStepFormProps } from './SecondStepForm';
import { SUPPORT_SIGN_IN_SCREEN } from './SupportSignInForm';

export function SecondStepPage(props: SecondStepFormProps) {
    return (
        <SignInFrame>
            <SecondStepForm
                supportForm={SUPPORT_SIGN_IN_SCREEN}
                {...props}
                // Here its heading is the page's own, so it is as large as the others.
                className="[&_h2]:text-h1"
            />
        </SignInFrame>
    );
}
