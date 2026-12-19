import { useEffect, useMemo, useState } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { useTranslation } from 'react-i18next';
import { toast } from 'sonner';
import { Plus, Trash } from '@phosphor-icons/react';
import { MyButton } from '@/components/design-system/button';
import { formatMoney } from '@/components/design-system/money-cell';
import { RadioGroup, RadioGroupItem } from '@/components/ui/radio-group';
import { SectionCard, PlainSelect } from '@/routes/commerce/-components/CatalogueBits';
import type { TaxClass } from '@/routes/commerce/-shared/commerce-types';
import { Field, OrderErrorAlert, OrderNotice, inputClass } from '@/routes/commerce/orders/-components/order-ui';
import { type OrderError, readOrderError } from '@/routes/commerce/orders/-shared/order-errors';
import { SHIPPING_BASES, type ShippingBasis, type ShippingRule, saveShippingRule, shippingRuleKeys } from './shipping-api';
import {
    MAX_TIERS,
    type ShippingRuleForm as RuleForm,
    exampleQuote,
    formOf,
    newTierRow,
    shippingChanged,
    shippingProblems,
    shippingRuleBody,
    unreachableTiers,
    withBasis,
} from './shipping-rule-form';

const NS = 'commerceSettingsShipping';
const amountInput = (value: string) => value.replace(/[^\d.]/g, '').slice(0, 13);

/**
 * The delivery charge card: basis, tiers, free-delivery limit, COD charge and tax class, with an
 * example cart priced the way checkout prices it. A save never edits the stored rule: the
 * server archives it and stores a new one (`replaces_id` = the rule loaded here).
 */
export function ShippingRuleForm({
    rule,
    editable,
    taxMode,
    taxClasses,
    onReload,
}: {
    rule: ShippingRule;
    editable: boolean;
    taxMode: string | null;
    taxClasses: TaxClass[];
    onReload: () => Promise<ShippingRule | undefined>;
}) {
    const { t } = useTranslation('commerce');
    const { t: tr } = useTranslation(NS);
    const queryClient = useQueryClient();
    const [form, setForm] = useState<RuleForm>(() => formOf(rule));
    const [tried, setTried] = useState(false);
    const [error, setError] = useState<OrderError | null>(null);
    const [conflict, setConflict] = useState<string | null>(null);
    const [exampleGoods, setExampleGoods] = useState('1200');
    const [exampleWeight, setExampleWeight] = useState('1000');

    useEffect(() => setForm(formOf(rule)), [rule]);

    const problems = shippingProblems(form, taxMode);
    const has = (code: string, row?: number) =>
        tried && problems.some((p) => p.code === code && (row === undefined || p.row === row));
    const changed = shippingChanged(rule, form);
    const unreachable = unreachableTiers(form);
    const tiered = form.basis !== 'FLAT';
    const unit = form.basis === 'WEIGHT' ? tr('rule.grams') : tr('rule.rupees');
    const quote = exampleQuote(form, Number(exampleGoods) || 0, Number(exampleWeight) || 0);
    const classOptions = useMemo(
        () =>
            taxClasses
                .filter((taxClass) => taxClass.status !== 'ARCHIVED')
                .map((taxClass) => ({ value: taxClass.id, label: `${taxClass.code} · ${taxClass.name}` })),
        [taxClasses]
    );

    const setRow = (index: number, patch: Partial<{ up_to: string; charge: string }>) =>
        setForm((current) => ({
            ...current,
            tiers: current.tiers.map((row, i) => (i === index ? { ...row, ...patch } : row)),
        }));

    const save = async () => {
        setTried(true);
        setError(null);
        setConflict(null);
        if (problems.length > 0 || !changed) return;
        try {
            const fresh = await saveShippingRule(shippingRuleBody(form, rule.id));
            // The answer is the stored rule: no refetch (a read may still hit the replica).
            queryClient.setQueryData(shippingRuleKeys.all(), fresh);
            setTried(false);
            toast.success(tr('rule.saved'));
        } catch (failure) {
            const read = readOrderError(failure);
            if (read.status === 409) setConflict(read.message || tr('conflict'));
            else setError(read);
        }
    };

    const reload = async () => {
        const fresh = await onReload();
        setConflict(null);
        setTried(false);
        if (fresh) setForm(formOf(fresh));
    };

    return (
        <SectionCard
            title={tr('rule.title')}
            description={editable ? tr('rule.description') : tr('readOnly')}
            actions={
                editable ? (
                    <MyButton
                        type="button"
                        buttonType="primary"
                        scale="medium"
                        disable={!changed}
                        onAsyncClick={save}
                        loadingText={t('common.saving')}
                    >
                        {t('common.save')}
                    </MyButton>
                ) : undefined
            }
        >
            {conflict && (
                <OrderNotice
                    tone="warning"
                    action={
                        <MyButton type="button" buttonType="secondary" scale="small" onAsyncClick={reload}>
                            {tr('reload')}
                        </MyButton>
                    }
                >
                    <p>{conflict}</p>
                </OrderNotice>
            )}
            <OrderErrorAlert error={error} />
            {!rule.id && (
                <OrderNotice tone="info">
                    <p>{tr('rule.none')}</p>
                </OrderNotice>
            )}

            <fieldset className="flex flex-col gap-2">
                <legend className="mb-1.5 text-caption text-muted-foreground">{tr('rule.basis.label')}</legend>
                <RadioGroup
                    value={form.basis}
                    disabled={!editable}
                    onValueChange={(value) => setForm((current) => withBasis(current, value as ShippingBasis))}
                    className="grid grid-cols-1 gap-2 sm:grid-cols-3"
                >
                    {SHIPPING_BASES.map((basis) => (
                        <label
                            key={basis}
                            className="flex cursor-pointer items-start gap-2 rounded-lg border border-border p-3"
                        >
                            <RadioGroupItem
                                value={basis}
                                className="mt-0.5"
                                aria-label={tr(`rule.basis.options.${basis}`)}
                            />
                            <span className="flex flex-col gap-0.5">
                                <span className="text-body text-foreground">{tr(`rule.basis.options.${basis}`)}</span>
                                <span className="text-caption text-muted-foreground">
                                    {tr(`rule.basis.hints.${basis}`)}
                                </span>
                            </span>
                        </label>
                    ))}
                </RadioGroup>
            </fieldset>

            <div className="flex flex-col gap-2">
                <span className="text-caption text-muted-foreground">{tr('rule.tiers.label')}</span>
                {(tiered ? form.tiers : form.tiers.slice(0, 1)).map((row, index, rows) => {
                    const last = index === rows.length - 1;
                    const upToId = `shipping-tier-upto-${index}`;
                    const chargeId = `shipping-tier-charge-${index}`;
                    return (
                        <div key={row.key} className="flex flex-col gap-2 rounded-md border border-border p-3 sm:flex-row sm:items-start">
                            {tiered && (
                                <Field
                                    label={tr('rule.tiers.upTo', { unit })}
                                    htmlFor={upToId}
                                    className="sm:w-48"
                                    error={
                                        has('tierUpTo', index)
                                            ? tr('errors.tierUpTo', { unit })
                                            : has('tierOrder', index)
                                              ? tr('errors.tierOrder')
                                              : null
                                    }
                                >
                                    {last ? (
                                        <span id={upToId} className="flex h-9 items-center text-body text-muted-foreground">
                                            {tr('rule.tiers.andAbove')}
                                        </span>
                                    ) : (
                                        <input
                                            id={upToId}
                                            inputMode="decimal"
                                            disabled={!editable}
                                            className={inputClass}
                                            value={row.up_to}
                                            aria-invalid={has('tierUpTo', index) || has('tierOrder', index) || undefined}
                                            onChange={(event) => setRow(index, { up_to: amountInput(event.target.value) })}
                                        />
                                    )}
                                </Field>
                            )}
                            <Field
                                label={tr('rule.tiers.charge')}
                                htmlFor={chargeId}
                                className="sm:w-48"
                                error={has('tierCharge', index) ? tr('errors.amount') : null}
                                hint={unreachable.includes(index) ? tr('rule.tiers.unreachable') : undefined}
                            >
                                <input
                                    id={chargeId}
                                    inputMode="decimal"
                                    disabled={!editable}
                                    className={inputClass}
                                    value={row.charge}
                                    aria-invalid={has('tierCharge', index) || undefined}
                                    onChange={(event) => setRow(index, { charge: amountInput(event.target.value) })}
                                />
                            </Field>
                            {tiered && editable && rows.length > 1 && (
                                <MyButton
                                    type="button"
                                    buttonType="text"
                                    scale="medium"
                                    className="sm:mt-6"
                                    aria-label={tr('rule.tiers.remove', { row: index + 1 })}
                                    onClick={() =>
                                        setForm((current) => ({
                                            ...current,
                                            tiers: current.tiers.filter((_, i) => i !== index),
                                        }))
                                    }
                                >
                                    <Trash size={16} />
                                </MyButton>
                            )}
                        </div>
                    );
                })}
                {unreachable.length > 0 && (
                    <OrderNotice tone="warning">
                        <p>{tr('rule.tiers.unreachableNote')}</p>
                    </OrderNotice>
                )}
                {tiered && editable && form.tiers.length < MAX_TIERS && (
                    <div>
                        <MyButton
                            type="button"
                            buttonType="secondary"
                            scale="small"
                            onClick={() =>
                                setForm((current) => ({
                                    ...current,
                                    // A new row goes before the open "and above" row.
                                    tiers: [...current.tiers.slice(0, -1), newTierRow(), ...current.tiers.slice(-1)],
                                }))
                            }
                        >
                            <Plus size={14} />
                            {tr('rule.tiers.add')}
                        </MyButton>
                    </div>
                )}
            </div>

            <div className="grid gap-4 md:grid-cols-3">
                <Field
                    label={tr('rule.freeAbove.label')}
                    htmlFor="shipping-free-above"
                    hint={tr('rule.freeAbove.hint')}
                    error={has('freeAbove') ? tr('errors.amount') : null}
                >
                    <input
                        id="shipping-free-above"
                        inputMode="decimal"
                        disabled={!editable}
                        className={inputClass}
                        value={form.free_above}
                        onChange={(event) =>
                            setForm((current) => ({ ...current, free_above: amountInput(event.target.value) }))
                        }
                    />
                </Field>
                <Field
                    label={tr('rule.codCharge.label')}
                    htmlFor="shipping-cod-charge"
                    hint={tr('rule.codCharge.hint')}
                    error={has('codCharge') ? tr('errors.amount') : null}
                >
                    <input
                        id="shipping-cod-charge"
                        inputMode="decimal"
                        disabled={!editable}
                        className={inputClass}
                        value={form.cod_charge}
                        onChange={(event) =>
                            setForm((current) => ({ ...current, cod_charge: amountInput(event.target.value) }))
                        }
                    />
                </Field>
                <div className="flex flex-col gap-1.5">
                    <PlainSelect
                        label={tr('rule.taxClass.label')}
                        value={form.tax_class_id}
                        onChange={(value) => setForm((current) => ({ ...current, tax_class_id: value }))}
                        options={classOptions}
                        noneLabel={tr('rule.taxClass.none')}
                        disabled={!editable}
                        invalid={has('taxClassRequired')}
                    />
                    {has('taxClassRequired') ? (
                        <p role="alert" className="text-caption text-danger-600">
                            {tr('errors.taxClassRequired')}
                        </p>
                    ) : (
                        <p className="text-caption text-muted-foreground">
                            {taxMode === 'REGULAR' ? tr('rule.taxClass.hintRegular') : tr('rule.taxClass.hint')}
                        </p>
                    )}
                </div>
            </div>

            <div className="flex flex-col gap-2 rounded-md bg-neutral-50 p-3">
                <span className="text-caption text-muted-foreground">{tr('rule.example.label')}</span>
                <div className="flex flex-wrap items-end gap-3">
                    <Field label={tr('rule.example.goods')} htmlFor="shipping-example-goods" className="w-36">
                        <input
                            id="shipping-example-goods"
                            inputMode="decimal"
                            className={inputClass}
                            value={exampleGoods}
                            onChange={(event) => setExampleGoods(amountInput(event.target.value))}
                        />
                    </Field>
                    {form.basis === 'WEIGHT' && (
                        <Field label={tr('rule.example.weight')} htmlFor="shipping-example-weight" className="w-36">
                            <input
                                id="shipping-example-weight"
                                inputMode="numeric"
                                className={inputClass}
                                value={exampleWeight}
                                onChange={(event) => setExampleWeight(event.target.value.replace(/[^\d]/g, '').slice(0, 9))}
                            />
                        </Field>
                    )}
                    <p className="pb-2 text-body text-foreground" data-testid="shipping-example">
                        {quote === null
                            ? tr('rule.example.incomplete')
                            : quote.free
                              ? tr('rule.example.free', { goods: formatMoney(Number(exampleGoods) || 0) })
                              : tr('rule.example.pays', {
                                    goods: formatMoney(Number(exampleGoods) || 0),
                                    charge: formatMoney(quote.charge),
                                })}
                    </p>
                </div>
            </div>
            {editable && <p className="text-caption text-muted-foreground">{tr('appliesFromNow')}</p>}
        </SectionCard>
    );
}
