import { useTranslation } from "react-i18next";

import {
  AlertDialog, AlertDialogAction, AlertDialogCancel, AlertDialogContent, AlertDialogDescription, AlertDialogFooter,
  AlertDialogHeader, AlertDialogTitle,
} from "@/components/ui/alert-dialog";

/** Asked before leaving a running class, from the button, the back key or a link. */
export const LeaveClassDialog: React.FC<{ open: boolean; onStay(): void; onLeave(): void }> = ({ open, onStay, onLeave }) => {
  const { t } = useTranslation("aiClass");
  return (
    <AlertDialog open={open} onOpenChange={(next) => !next && onStay()}>
      <AlertDialogContent className="max-w-vw-90 rounded-2xl sm:max-w-md">
        <AlertDialogHeader>
          <AlertDialogTitle>{t("leave.title")}</AlertDialogTitle>
          <AlertDialogDescription>{t("leave.body")}</AlertDialogDescription>
        </AlertDialogHeader>
        <AlertDialogFooter className="gap-2">
          <AlertDialogCancel className="min-h-11">{t("leave.stay")}</AlertDialogCancel>
          <AlertDialogAction className="min-h-11" onClick={onLeave}>
            {t("leave.confirm")}
          </AlertDialogAction>
        </AlertDialogFooter>
      </AlertDialogContent>
    </AlertDialog>
  );
};
