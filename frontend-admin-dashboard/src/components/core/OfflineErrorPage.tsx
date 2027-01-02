import { ArrowsClockwise } from '@phosphor-icons/react';
import { MyButton } from '../design-system/button';
import { FullPageNotice } from './full-page-notice';

export function OfflineErrorPage() {
    return (
        <FullPageNotice
            title="You are offline"
            tone="warning"
            actions={
                <MyButton className="w-full sm:w-auto" onClick={() => window.location.reload()}>
                    <ArrowsClockwise size={16} />
                    Try again
                </MyButton>
            }
        >
            <p>Check your internet connection, then try again.</p>
        </FullPageNotice>
    );
}
