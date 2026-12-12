/**
 * 'YYYY-MM-DD' for an <input type="date">, in local time. toISOString() gives the UTC date,
 * which east of UTC (India is UTC+5:30) turns local midnight into the previous day.
 */
export function toDateInputValue(d: Date): string {
    const pad = (n: number) => String(n).padStart(2, '0');
    return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
}

interface InstallmentDates {
    startDate?: string;
    endDate?: string;
    dueDate?: string;
}

/** Which of an instalment's dates fall before its start date. 'YYYY-MM-DD' strings compare as dates. */
export function installmentDateOrderError(inst: InstallmentDates): { end: boolean; due: boolean } {
    const start = inst.startDate || '';
    return {
        end: !!start && !!inst.endDate && inst.endDate < start,
        due: !!start && !!inst.dueDate && inst.dueDate < start,
    };
}

/** True when any instalment of any fee type ends or falls due before it starts. */
export function hasInstallmentDateOrderError(
    feeTypes: { hasInstallment: boolean; installments: InstallmentDates[] }[]
): boolean {
    return feeTypes.some(
        (ft) =>
            ft.hasInstallment &&
            ft.installments.some((inst) => {
                const err = installmentDateOrderError(inst);
                return err.end || err.due;
            })
    );
}
