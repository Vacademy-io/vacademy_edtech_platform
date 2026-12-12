import { useMemo } from 'react';
import { SendWhatsAppDialog } from '@/routes/manage-students/students-list/-components/students-list/student-list-section/bulk-actions/send-message-dialog';
import { useEnrollRequestsDialogStore } from '../bulk-actions-store';

/** Send WhatsApp to one or many enroll requests, with the students list's dialog. */
export const SendMessageDialog = () => {
    const { isSendMessageOpen, bulkActionInfo, selectedStudent, isBulkAction, closeAllDialogs } =
        useEnrollRequestsDialogStore();
    const students = useMemo(() => {
        if (isBulkAction) return bulkActionInfo?.selectedStudents || [];
        return selectedStudent ? [selectedStudent] : [];
    }, [isBulkAction, bulkActionInfo, selectedStudent]);
    return (
        <SendWhatsAppDialog open={isSendMessageOpen} students={students} onClose={closeAllDialogs} />
    );
};
