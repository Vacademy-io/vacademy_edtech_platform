import { createContext, useContext } from "react";
import axios from "axios";
import { useQuery } from "@tanstack/react-query";
import { useTranslation } from "react-i18next";
import { GET_PUBLIC_DEFAULT_CUSTOM_FIELDS } from "@/constants/urls";
import { CustomFieldRenderer } from "@/components/common/custom-fields/CustomFieldRenderer";
import {
  FieldRenderType,
  getFieldRenderType,
  parseDropdownOptions,
} from "@/components/common/enroll-by-invite/-utils/custom-field-helpers";
import { isBlankPhone, validatePhoneField } from "@/lib/phone-validation";

/**
 * The site-level settings of the course page's "Enroll" popup
 * (catalogue globalSettings.enrollForm, edited in the website builder under
 * Global Settings → Enrollment form). Absent keys keep the old popup: email
 * OTP and only name + email + phone.
 */
export type EnrollVerification = "email" | "phone" | "either";

export interface EnrollFormSettings {
  verification?: EnrollVerification;
  askDefaultFields?: boolean;
}

export const enrollVerificationOf = (
  settings: EnrollFormSettings | undefined | null,
): EnrollVerification => {
  const v = settings?.verification;
  return v === "phone" || v === "either" ? v : "email";
};

/** One row of GET /open/common/custom-fields/defaults. */
export interface DefaultCustomField {
  id: string;
  is_mandatory?: boolean | null;
  individual_order?: number | null;
  custom_field: {
    id: string;
    fieldKey: string;
    fieldName: string;
    fieldType: string;
    config?: string | null;
    formOrder?: number | null;
    isMandatory?: boolean | null;
  };
}

/**
 * Default fields this popup must never ask:
 * - name / email / phone (and the split-name parts) are already its own boxes;
 * - username / password are account credentials, not profile answers — ~300
 *   institutes carry them in a legacy default seed, and asking here would save
 *   a password as a plain custom-field value;
 * - batch is decided by the course being bought.
 */
const SKIPPED_KEY =
  /^(full_name|name|first_name|middle_name|last_name|email|phone_number|phone|mobile_number|mobile|username|user_name|password|batch)(_inst_.*)?$/i;

const isMandatory = (f: DefaultCustomField) =>
  f.is_mandatory ?? f.custom_field.isMandatory ?? false;

const orderOf = (f: DefaultCustomField) =>
  f.individual_order ?? f.custom_field.formOrder ?? Number.MAX_SAFE_INTEGER;

export const useEnrollDefaultFields = (instituteId: string, enabled: boolean) =>
  useQuery({
    queryKey: ["PUBLIC_DEFAULT_CUSTOM_FIELDS", instituteId],
    queryFn: async () => {
      const res = await axios.get<DefaultCustomField[]>(GET_PUBLIC_DEFAULT_CUSTOM_FIELDS, {
        params: { instituteId },
      });
      const rows = Array.isArray(res.data) ? res.data : [];
      const seen = new Set<string>();
      return rows
        .filter((f) => f.custom_field?.id && !SKIPPED_KEY.test(f.custom_field.fieldKey || ""))
        .filter((f) => (seen.has(f.custom_field.id) ? false : (seen.add(f.custom_field.id), true)))
        .sort((a, b) => orderOf(a) - orderOf(b));
    },
    enabled: enabled && !!instituteId,
    staleTime: 5 * 60 * 1000,
  });

/** Field id → error message; empty when every answer is acceptable. */
export const validateDefaultFields = (
  fields: DefaultCustomField[],
  values: Record<string, string>,
  requiredMessage: (fieldName: string) => string,
): Record<string, string> => {
  const errors: Record<string, string> = {};
  for (const f of fields) {
    const cf = f.custom_field;
    const value = values[cf.id] ?? "";
    if (getFieldRenderType(cf.fieldKey, cf.fieldType) === FieldRenderType.PHONE) {
      // The phone widget pre-fills the dial code, so "non-empty" always passes.
      const err = validatePhoneField(value, { required: isMandatory(f), label: cf.fieldName });
      if (err) errors[cf.id] = err;
    } else if (isMandatory(f) && !value.trim()) {
      errors[cf.id] = requiredMessage(cf.fieldName);
    }
  }
  return errors;
};

/**
 * What /v1/learner/enroll takes as custom_field_values. Blank answers are left
 * out — including a phone box holding only its pre-filled dial code.
 */
export const toCustomFieldValues = (
  fields: DefaultCustomField[],
  values: Record<string, string>,
): Array<{ custom_field_id: string; value: string }> =>
  fields
    .map((f) => {
      const cf = f.custom_field;
      const value = (values[cf.id] ?? "").trim();
      const isPhone = getFieldRenderType(cf.fieldKey, cf.fieldType) === FieldRenderType.PHONE;
      return { custom_field_id: cf.id, value: isPhone && isBlankPhone(value) ? "" : value };
    })
    .filter((v) => v.value !== "");

/**
 * The popup's answers, read by its payment forms when they call enroll. A
 * context rather than a prop so the four gateway forms don't each need one.
 */
export const EnrollCustomFieldValuesContext = createContext<
  Array<{ custom_field_id: string; value: string }>
>([]);

export const useEnrollCustomFieldValues = () => useContext(EnrollCustomFieldValuesContext);

interface EnrollDefaultFieldsProps {
  fields: DefaultCustomField[];
  values: Record<string, string>;
  errors: Record<string, string>;
  onChange: (fieldId: string, value: string) => void;
  formId?: string;
}

export const EnrollDefaultFields = ({
  fields,
  values,
  errors,
  onChange,
  formId,
}: EnrollDefaultFieldsProps) => {
  const { t } = useTranslation("coursePlayerA");
  return (
    <>
      {fields.map((f) => {
        const cf = f.custom_field;
        const options =
          cf.config && cf.config !== "{}" ? parseDropdownOptions(cf.config) : [];
        return (
          <div key={cf.id} className="space-y-1">
            <label className="block text-sm font-medium text-gray-700">
              {cf.fieldName}
              {isMandatory(f) && <span className="ms-1 text-red-500">*</span>}
            </label>
            <CustomFieldRenderer
              formId={formId}
              type={getFieldRenderType(cf.fieldKey, cf.fieldType)}
              name={cf.fieldKey}
              placeholder={t("enrollmentPaymentDialog.enterField", {
                fieldName: cf.fieldName.toLowerCase(),
              })}
              value={values[cf.id] || ""}
              onChange={(val) => onChange(cf.id, String(val))}
              options={options}
              config={cf.config ?? undefined}
              required={isMandatory(f)}
            />
            {errors[cf.id] && <p className="text-red-500 text-sm">{errors[cf.id]}</p>}
          </div>
        );
      })}
    </>
  );
};
