import { NotePencil } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { getTerminology } from '@/components/common/layout-container/sidebar/utils';
import { ContentTerms, SystemTerms } from '@/routes/settings/-components/NamingSettings';
import { PageHeader } from '@/components/design-system/page-header';
import { TabCount, Tabs, TabsList, TabsTrigger } from '@/components/ui/tabs';

export type ChatView = 'messages' | 'reports';

interface ChatPageHeaderProps {
    view: ChatView;
    onViewChange?: (view: ChatView) => void;
    onNewMessage?: () => void;
    /** Unread messages across the listed conversations, shown on the Messages tab. */
    unreadTotal?: number;
}

/**
 * Page header for In-App Messages: title, one-line description, the "New message" action and
 * the Messages / Reports tabs. Tabs and the action are omitted when no handler is given (e.g. while
 * chat is switched off for the institute).
 */
export function ChatPageHeader({
    view,
    onViewChange,
    onNewMessage,
    unreadTotal = 0,
}: ChatPageHeaderProps) {
    const batch = getTerminology(ContentTerms.Batch, SystemTerms.Batch).toLowerCase();
    return (
        <div className="flex shrink-0 flex-col gap-3">
            <PageHeader
                title="In-App Messages"
                description={`Direct messages, one group per ${batch}, and a community you can moderate.`}
                actions={
                    onNewMessage && (
                        <MyButton buttonType="primary" scale="medium" onClick={onNewMessage}>
                            <NotePencil size={16} />
                            New message
                        </MyButton>
                    )
                }
            />

            {onViewChange && (
                <Tabs value={view} onValueChange={(next) => onViewChange(next as ChatView)}>
                    <TabsList variant="line">
                        <TabsTrigger value="messages">
                            Messages
                            {unreadTotal > 0 && (
                                <TabCount>{unreadTotal > 99 ? '99+' : unreadTotal}</TabCount>
                            )}
                        </TabsTrigger>
                        <TabsTrigger value="reports">Reports review</TabsTrigger>
                    </TabsList>
                </Tabs>
            )}
        </div>
    );
}
