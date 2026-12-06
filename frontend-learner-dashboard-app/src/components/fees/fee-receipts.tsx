import { useState } from "react";
import { useTranslation } from "react-i18next";
import { DownloadSimple, SpinnerGap } from "@phosphor-icons/react";
import { toast } from "sonner";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { MyButton } from "@/components/design-system/button";
import { downloadLink } from "@/lib/download/save-file";
import { formatCurrency } from "@/lib/formatters";
import { fetchReceiptDownloadUrl } from "./fees-api";
import type { Receipt } from "./fees-model";
import { fmtDay } from "./fee-plan-card";

/** Receipts for payments already made, newest first, each with its PDF when the institute has issued one. */
export function FeeReceipts({ receipts, loading }: { receipts: Receipt[]; loading: boolean }) {
  const { t } = useTranslation("fees");
  const [downloading, setDownloading] = useState<string | null>(null);

  const download = async (receipt: Receipt) => {
    if (downloading) return;
    setDownloading(receipt.id);
    try {
      const { url, fileName } = await fetchReceiptDownloadUrl(receipt.id);
      await downloadLink(url, fileName);
    } catch (error) {
      console.error("[Fees] receipt download failed", error);
      toast.error(t("receipts.downloadFailed"));
    } finally {
      setDownloading(null);
    }
  };

  return (
    <Card>
      <CardHeader className="pb-2">
        <CardTitle className="text-subtitle">{t("receipts.title")}</CardTitle>
      </CardHeader>
      <CardContent>
        {loading ? (
          <p className="flex items-center gap-2 py-2 text-caption text-muted-foreground" role="status">
            <SpinnerGap className="size-4 animate-spin" aria-hidden />
            {t("receipts.loading")}
          </p>
        ) : receipts.length === 0 ? (
          <p className="py-2 text-caption text-muted-foreground">{t("receipts.none")}</p>
        ) : (
          <ul className="divide-y divide-border">
            {receipts.map((receipt) => (
              <li key={receipt.id} className="flex flex-col gap-2 py-3 sm:flex-row sm:items-center sm:justify-between">
                <div className="min-w-0">
                  <p className="font-semibold tabular-nums text-foreground">
                    {formatCurrency(receipt.amount, receipt.currency)}
                    {receipt.mode ? (
                      <span className="font-normal text-muted-foreground">
                        {" · "}
                        {t(`receipts.mode.${receipt.mode}`)}
                      </span>
                    ) : null}
                  </p>
                  <p className="text-caption text-muted-foreground">
                    {[fmtDay(receipt.date), receipt.number ? t("receipts.number", { number: receipt.number }) : ""]
                      .filter(Boolean)
                      .join(" · ")}
                  </p>
                  {receipt.description && (
                    <p className="truncate text-caption text-muted-foreground">{receipt.description}</p>
                  )}
                </div>
                {receipt.canDownload ? (
                  <MyButton
                    buttonType="secondary"
                    scale="medium"
                    className="min-w-0 shrink-0 gap-2"
                    onClick={() => void download(receipt)}
                    disable={downloading !== null}
                    aria-label={t("receipts.downloadNamed", { number: receipt.number || fmtDay(receipt.date) })}
                  >
                    {downloading === receipt.id ? (
                      <SpinnerGap className="size-4 animate-spin" aria-hidden />
                    ) : (
                      <DownloadSimple className="size-4" aria-hidden />
                    )}
                    {t("receipts.download")}
                  </MyButton>
                ) : (
                  <p className="shrink-0 text-caption text-muted-foreground">{t("receipts.noPdf")}</p>
                )}
              </li>
            ))}
          </ul>
        )}
      </CardContent>
    </Card>
  );
}
