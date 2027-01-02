import { sanitizeContentHtml } from "@/lib/sanitize-content-html";
import {
  Dialog,
  DialogContent,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";

interface NotePreviewDialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  title: string;
  htmlContent: string;
}

export function NotePreviewDialog({
  open,
  onOpenChange,
  title,
  htmlContent,
}: NotePreviewDialogProps) {
  return (
    <Dialog open={open} onOpenChange={onOpenChange}>
      <DialogContent className="max-w-3xl max-h-screen-80 overflow-y-auto">
        <DialogHeader>
          <DialogTitle>{title}</DialogTitle>
        </DialogHeader>
        <div
          className="prose prose-sm max-w-none mt-4"
          dangerouslySetInnerHTML={{ __html: sanitizeContentHtml(htmlContent) }}
        />
      </DialogContent>
    </Dialog>
  );
}
