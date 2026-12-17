import { Link, useNavigate } from "@tanstack/react-router";
import { useTranslation } from "react-i18next";
import { ClipboardText } from "@phosphor-icons/react";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { MyButton } from "@/components/design-system/button";
import { useMySurveys } from "@/components/survey/use-my-surveys";
import { formatDate } from "@/lib/formatters";

const MAX_ROWS = 3;

/**
 * Surveys waiting for this learner, each opening the form directly. Renders
 * nothing when there is none left to fill, so the dashboard is unchanged for
 * institutes that never use surveys.
 */
export function SurveysCard() {
    const { t } = useTranslation("survey");
    const navigate = useNavigate();
    const { data } = useMySurveys();
    const pending = (data ?? []).filter((s) => !s.submitted);
    if (pending.length === 0) return null;

    return (
        <Card className="border-primary-200">
            <CardHeader className="flex-row items-center justify-between gap-2 space-y-0 pb-2">
                <CardTitle className="flex items-center gap-2 text-subtitle">
                    <ClipboardText className="size-5 text-primary-500" />
                    {t("list.title")}
                </CardTitle>
                {pending.length > MAX_ROWS && (
                    <Link to="/surveys" className="text-caption font-semibold text-primary-500">
                        {t("widget.viewAll", { count: pending.length })}
                    </Link>
                )}
            </CardHeader>
            <CardContent>
                <ul className="divide-y divide-border">
                    {pending.slice(0, MAX_ROWS).map((s) => {
                        const closes = s.ends_at ? new Date(s.ends_at) : null;
                        return (
                            <li
                                key={s.id}
                                className="flex flex-col gap-2 py-3 sm:flex-row sm:items-center sm:justify-between"
                            >
                                <div className="min-w-0">
                                    <p className="truncate font-semibold text-foreground">{s.title}</p>
                                    <p className="text-caption text-muted-foreground">
                                        {t("list.questions", { count: s.question_count })}
                                        {closes && !Number.isNaN(closes.getTime())
                                            ? ` · ${t("list.closesOn", {
                                                  date: formatDate(closes, { day: "numeric", month: "short" }),
                                              })}`
                                            : null}
                                    </p>
                                </div>
                                <MyButton
                                    buttonType="primary"
                                    scale="medium"
                                    className="shrink-0"
                                    onClick={() =>
                                        navigate({ to: "/surveys/$surveyId", params: { surveyId: s.id } })
                                    }
                                >
                                    {t("list.fill")}
                                </MyButton>
                            </li>
                        );
                    })}
                </ul>
            </CardContent>
        </Card>
    );
}
