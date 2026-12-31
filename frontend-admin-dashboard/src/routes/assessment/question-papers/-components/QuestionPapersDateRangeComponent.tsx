import { z } from 'zod';
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { useTranslation } from 'react-i18next';
import { dateRangeFormSchema } from '../-utils/date-range-form-schema';
import {
    Form,
    FormControl,
    FormField,
    FormItem,
    FormLabel,
    FormMessage,
} from '@/components/ui/form';
import { Input } from '@/components/ui/input';
import { Button } from '@/components/ui/button';
import { Popover, PopoverContent, PopoverTrigger } from '@/components/ui/popover';
import { CalendarBlank, X } from '@phosphor-icons/react';
import { PopoverClose } from '@radix-ui/react-popover';
import { actionName } from '@/lib/action-names';

export const QuestionPapersDateRangeComponent = () => {
    const { t } = useTranslation('assessmentQuestionPapersDateRange');
    const form = useForm<z.infer<typeof dateRangeFormSchema>>({
        resolver: zodResolver(dateRangeFormSchema),
        defaultValues: {
            startDate: '',
            endDate: '',
        },
        mode: 'onChange', // Validate as user types
    });

    const { handleSubmit, watch } = form;

    const onSubmit = (data: z.infer<typeof dateRangeFormSchema>) => {
        console.log(data);
    };

    const onInvalid = (err: unknown) => {
        console.log(err);
    };

    // Watch form fields
    const startDate = watch('startDate');
    const endDate = watch('endDate');

    // Determine if all fields are filled
    const isFormValid = !!startDate && !!endDate;

    return (
        <Popover>
            <PopoverTrigger title={actionName('pickDate')}>
                <Button title={actionName('pickDate')} variant="outline" className="-mt-1 p-0 px-2">
                    <CalendarBlank size={32} />
                </Button>
            </PopoverTrigger>
            <PopoverContent className="rounded-md !p-0">
                <div className="flex items-center justify-between border-b border-neutral-200">
                    <h2 className="p-4 text-title text-neutral-900">{t('heading')}</h2>
                    <PopoverClose className="border-none bg-transparent pe-4 shadow-none hover:bg-neutral-100">
                        <X size={18} className="text-neutral-600" />
                    </PopoverClose>
                </div>
                <Form {...form}>
                    <form
                        className="grid gap-4 rounded-md p-4"
                        onSubmit={handleSubmit(onSubmit, onInvalid)}
                    >
                        <FormField
                            control={form.control}
                            name="startDate"
                            render={({ field }) => (
                                <FormItem className="flex flex-col items-start justify-start gap-1">
                                    <FormLabel>{t('startDateLabel')}</FormLabel>
                                    <FormControl>
                                        <Input
                                            value={field.value}
                                            onChange={field.onChange}
                                            type="date"
                                            placeholder={'DD/MM/YYYY'}
                                            required
                                        />
                                    </FormControl>
                                    <FormMessage />
                                </FormItem>
                            )}
                        />
                        <FormField
                            control={form.control}
                            name="endDate"
                            render={({ field }) => (
                                <FormItem className="flex flex-col items-start justify-start gap-1">
                                    <FormLabel>{t('endDateLabel')}</FormLabel>
                                    <FormControl>
                                        <Input
                                            value={field.value}
                                            onChange={field.onChange}
                                            type="date"
                                            placeholder={'DD/MM/YYYY'}
                                            required
                                        />
                                    </FormControl>
                                    <FormMessage />
                                </FormItem>
                            )}
                        />
                        <Button
                            type="submit"
                            className="bg-primary-500 text-primary-foreground"
                            disabled={!isFormValid}
                        >
                            {t('doneButton')}
                        </Button>
                    </form>
                </Form>
            </PopoverContent>
        </Popover>
    );
};
