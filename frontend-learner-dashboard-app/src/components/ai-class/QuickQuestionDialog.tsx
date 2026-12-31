import { useEffect, useMemo } from "react";
import { zodResolver } from "@hookform/resolvers/zod";
import { Plus } from "@phosphor-icons/react";
import { useFieldArray, useForm } from "react-hook-form";
import { useTranslation } from "react-i18next";
import { z } from "zod";

import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from "@/components/ui/dialog";
import { Form, FormControl, FormDescription, FormField, FormItem, FormLabel, FormMessage } from "@/components/ui/form";
import { Input } from "@/components/ui/input";
import { RadioGroup, RadioGroupItem } from "@/components/ui/radio-group";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Textarea } from "@/components/ui/textarea";
import type { QuestionNow } from "@/lib/ai-class/protocol";

import { PanelButton } from "./PanelButton";
import {
  EMPTY_FORM, MOST_OPTIONS, NO_RIGHT, OPTION_CHARS, PROMPT_CHARS, questionFrom, SECONDS_CHOICES, type QuestionForm,
} from "./quick-question";
import { useNumbers } from "./use-numbers";

const draftOf = (form: QuestionForm) => ({
  prompt: form.prompt,
  options: form.options.map((o) => o.text),
  right: form.right,
  seconds: Number(form.seconds),
});

const letter = (place: number): string => String.fromCharCode(65 + place);

interface QuickQuestionDialogProps {
  open: boolean;
  onClose(): void;
  onAsk(question: QuestionNow): void;
  /**
   * What stands in the form while it is open, for a panel that comes and goes with its screen: the form begins with it,
   * and writes it down as it changes.
   */
  kept?: { current: QuestionForm | null };
}

/** An assistant types a question for the whole class: with choices, or without for a short typed answer. */
export const QuickQuestionDialog: React.FC<QuickQuestionDialogProps> = ({ open, onClose, onAsk, kept }) => {
  const { t } = useTranslation("aiClass");
  const { number } = useNumbers();
  const schema = useMemo(
    () =>
      z
        .object({
          prompt: z.string(),
          options: z.array(z.object({ text: z.string() })),
          right: z.string(),
          seconds: z.string(),
        })
        .superRefine((form, ctx) => {
          const made = questionFrom(draftOf(form));
          if (!("problem" in made)) return;
          ctx.addIssue({
            code: z.ZodIssueCode.custom,
            path: [made.problem === "prompt" ? "prompt" : "right"],
            message: t(`assist.ask.problem.${made.problem}`),
          });
        }),
    [t],
  );
  const form = useForm<QuestionForm>({ resolver: zodResolver(schema), defaultValues: kept?.current ?? EMPTY_FORM });
  const { fields, append } = useFieldArray({ control: form.control, name: "options" });

  const { watch, getValues } = form;
  useEffect(() => {
    if (!kept || !open) return;
    const changes = watch(() => {
      const { options, ...rest } = getValues();
      kept.current = { ...rest, options: options.map(({ text }) => ({ text })) };
    });
    return () => changes.unsubscribe();
  }, [kept, open, watch, getValues]);

  const close = () => {
    form.reset(EMPTY_FORM);
    if (kept) kept.current = null;
    onClose();
  };
  const send = (values: QuestionForm) => {
    const made = questionFrom(draftOf(values));
    if ("problem" in made) return;
    onAsk(made.question);
    close();
  };

  return (
    <Dialog open={open} onOpenChange={(next) => !next && close()}>
      <DialogContent className="max-h-screen-80 max-w-vw-90 overflow-y-auto rounded-2xl p-4 sm:max-w-lg sm:p-6">
        <DialogHeader>
          <DialogTitle className="px-6">{t("assist.ask.title")}</DialogTitle>
          <DialogDescription>{t("assist.ask.body")}</DialogDescription>
        </DialogHeader>
        <Form {...form}>
          <form onSubmit={form.handleSubmit(send)} className="flex flex-col gap-5">
            <FormField
              control={form.control}
              name="prompt"
              render={({ field }) => (
                <FormItem>
                  <FormLabel>{t("assist.ask.prompt")}</FormLabel>
                  <FormControl>
                    <Textarea
                      {...field}
                      maxLength={PROMPT_CHARS}
                      placeholder={t("assist.ask.promptPlaceholder")}
                      className="min-h-20 resize-none rounded-xl text-foreground"
                    />
                  </FormControl>
                  <FormMessage />
                </FormItem>
              )}
            />
            <FormField
              control={form.control}
              name="right"
              render={({ field }) => (
                <FormItem>
                  <FormLabel>{t("assist.ask.options")}</FormLabel>
                  <FormDescription>{t("assist.ask.optionsHint")}</FormDescription>
                  <FormControl>
                    <RadioGroup value={field.value} onValueChange={field.onChange} className="gap-2">
                      {fields.map((option, place) => (
                        <div key={option.id} className="flex items-center gap-3">
                          <RadioGroupItem
                            value={String(place)}
                            aria-label={t("assist.ask.markRight", { letter: letter(place) })}
                            title={t("assist.ask.markRight", { letter: letter(place) })}
                            className="size-5 shrink-0"
                          />
                          <Input
                            {...form.register(`options.${place}.text`)}
                            maxLength={OPTION_CHARS}
                            aria-label={t("reveal.option", { letter: letter(place) })}
                            placeholder={t("reveal.option", { letter: letter(place) })}
                            className="min-h-11 rounded-xl text-foreground"
                          />
                        </div>
                      ))}
                      <label className="flex min-h-11 items-center gap-3 text-body text-foreground">
                        <RadioGroupItem value={NO_RIGHT} className="size-5 shrink-0" />
                        {t("assist.ask.noRight")}
                      </label>
                    </RadioGroup>
                  </FormControl>
                  {fields.length < MOST_OPTIONS && (
                    <PanelButton type="button" buttonType="text" onClick={() => append({ text: "" })} className="min-h-11 min-w-0 gap-2 self-start px-1">
                      <Plus size={16} />
                      {t("assist.ask.addOption")}
                    </PanelButton>
                  )}
                  <FormMessage />
                </FormItem>
              )}
            />
            <FormField
              control={form.control}
              name="seconds"
              render={({ field }) => (
                <FormItem>
                  <FormLabel>{t("assist.ask.seconds")}</FormLabel>
                  <Select value={field.value} onValueChange={field.onChange}>
                    <FormControl>
                      <SelectTrigger className="min-h-11 rounded-xl">
                        <SelectValue />
                      </SelectTrigger>
                    </FormControl>
                    <SelectContent>
                      {SECONDS_CHOICES.map((seconds) => (
                        <SelectItem key={seconds} value={String(seconds)}>
                          {t("assist.ask.secondsValue", { count: seconds, formattedCount: number(seconds) })}
                        </SelectItem>
                      ))}
                    </SelectContent>
                  </Select>
                </FormItem>
              )}
            />
            <div className="flex flex-col-reverse gap-2 sm:flex-row sm:justify-end">
              <PanelButton type="button" buttonType="secondary" onClick={close} className="min-h-11">
                {t("assist.ask.cancel")}
              </PanelButton>
              <PanelButton type="submit" className="min-h-11">
                {t("assist.ask.send")}
              </PanelButton>
            </div>
          </form>
        </Form>
      </DialogContent>
    </Dialog>
  );
};
