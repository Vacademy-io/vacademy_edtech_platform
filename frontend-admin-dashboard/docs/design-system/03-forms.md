# 03. Forms

A form asks for what is needed, says what went wrong next to the field, and keeps what was typed.

## How to build one

`react-hook-form` and `zod`, the `Form` parts from `@/components/ui/form`, and the shared fields.

```tsx
import { useForm } from 'react-hook-form';
import { zodResolver } from '@hookform/resolvers/zod';
import { z } from 'zod';
import { Form, FormControl, FormField, FormItem, FormMessage } from '@/components/ui/form';
import { MyInput } from '@/components/design-system/input';
import { MyButton } from '@/components/design-system/button';
import SelectField from '@/components/design-system/select-field';

const schema = z.object({
    fullName: z.string().min(1, 'Enter the name'),
    role: z.string().min(1, 'Pick a role'),
});

const form = useForm<z.infer<typeof schema>>({
    resolver: zodResolver(schema),
    defaultValues: { fullName: '', role: '' },
});

<Form {...form}>
    <form onSubmit={form.handleSubmit(save)} className="flex flex-col gap-4">
        <FormField
            control={form.control}
            name="fullName"
            render={({ field }) => (
                <FormItem>
                    <FormControl>
                        <MyInput
                            label="Full name"
                            required
                            input={field.value}
                            onChangeFunction={field.onChange}
                            className="w-full"
                        />
                    </FormControl>
                    <FormMessage />
                </FormItem>
            )}
        />
        <SelectField
            control={form.control}
            name="role"
            label="Role"
            required
            options={[{ _id: 'teacher', value: 'teacher', label: 'Teacher' }]}
        />
        <div className="flex justify-end gap-2">
            <MyButton type="button" buttonType="secondary" onClick={cancel}>Cancel</MyButton>
            <MyButton type="button" onAsyncClick={form.handleSubmit(save)} loadingText="Saving…">
                Save
            </MyButton>
        </div>
    </form>
</Form>
```

`MyInput` takes `input` and `onChangeFunction`, not `value` and `onChange`. On a laptop it is 240px
wide; name a width (`w-full`, `w-32`) and that wins.

## Fields

- Every field has a label above it. The placeholder is an example, never the label.
- A label drawn by hand looks like the ones from `MyInput`: `text-body font-medium text-neutral-800`.
- A hint stands under the field in `text-caption text-neutral-600`, one sentence.
- Mark what is required with `required`. If nearly all of it is required, mark what is optional.
  By hand the star is `<span className="ms-0.5 text-danger-600">*</span>`, never typed into the text.
- Fields side by side start at the same height: `items-start` on the row, no `mt-*` on one of them.
- A choice field without a visible label gets an `aria-label`: `<SelectTrigger aria-label={t('role')}>`.
- Fields are 36px high, the same as buttons and filters beside them. Phones: full width.
- Dates are written day first ("16 Jul 2026") by the formatters. Money shows its currency.

## Which control

| The person has to | Use |
|---|---|
| say yes or no, in force at once | `Switch` |
| agree, or pick several from a short list | `Checkbox`, with margins at most: no corner, frame or colour of its own |
| pick one of two to five short words | `Segmented` |
| pick one of a few that need a sentence | `ChoiceCard` |
| pick one from a list | `SelectField` |
| pick one from more than about eight | `SearchableSelect` |
| pick several from a list | `MultiSelectField` |

## Sections

- A long form is cut into `SectionCard`s with plain titles: "Who gets it", "When it goes out".
- Rarely used settings are folded under one line that says what is inside.
- A group inside a card is `rounded-lg border border-neutral-200 bg-neutral-50 p-4`. A tint in the
  institute's colour means "picked", nothing else.
- A job in several parts uses `Steps` at the top. The buttons are `Back` and the name of the next
  thing. Going back keeps everything.
- The save bar stays in reach on a long form, and says when something is not saved yet.

## When it is wrong

- The message stands under its field, in words that say what to do: "Enter a 10-digit number", not
  "Invalid input".
- Check a field when the person leaves it, and everything on saving. Do not complain while they
  are typing.
- When saving fails, keep the form as it is and say why. A short `toast` alone is not enough.
- When something outside the form blocks saving, say it at the button.

## Saving

- `onAsyncClick` shows the spinner and stops a second click.
- Afterwards say what happened, with the same verb as the button: "Saved", "Sent to 24 students".
- Leaving with unsaved changes asks first.

## Not like this

- ❌ `<input>` or `<select>` with its own state and no check.
- ❌ A label inside the field that disappears when you type.
- ❌ An icon in front of every label.
- ❌ Twenty fields on one screen, half of them optional.
- ❌ Two filled buttons at the end.
