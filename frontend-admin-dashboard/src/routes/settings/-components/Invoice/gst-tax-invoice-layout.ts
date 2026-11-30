/**
 * A GST tax invoice layout (letterhead, customer grid, one tax column per configured component
 * such as CGST and SGST, amount in words, notes & terms, signature), offered from
 * Settings > Invoice > PDF templates. Every value is a placeholder filled from the institute's
 * own data and invoice settings: logo (Invoice logo, else institute logo), name, registered
 * name, address, PIN, contact, website, GSTIN, SAC, tax components and notes & terms. Once
 * created it is an ordinary HTML template the admin can recolour or reword in the editor.
 */
export const GST_TAX_INVOICE_LAYOUT_HTML = `<!DOCTYPE html>
<html>
<head>
<meta charset="UTF-8"/>
<title>Tax Invoice</title>
<style>
    @page { size: A4; margin: 11mm 8mm 10mm 8mm; }
    * { margin: 0; padding: 0; box-sizing: border-box; }
    body { font-family: Arial, Helvetica, sans-serif; font-size: 10.5px; line-height: 1.4; color: #222222; }
    table { border-collapse: collapse; width: 100%; }
    .inset { margin: 0 20px; }

    /* Letterhead */
    .hdr { border: 2px solid #4B5563; }
    .hdr td { vertical-align: top; }
    .hdr .logo-cell { width: 46%; background: #F2F2F2; padding: 8px 10px 34px 10px; border-right: 2px solid #4B5563; }
    .hdr .logo-cell img { max-width: 297px; max-height: 100px; }
    .hdr .org-cell { padding: 8px 10px 8px 10px; font-size: 10.8px; line-height: 1.5; }

    .title { text-align: center; font-size: 21px; font-weight: bold; color: #172554; padding: 12px 0 10px 0; }

    /* Customer / invoice details */
    .meta td { border: 1px solid #B6C0CC; padding: 6px 6px; vertical-align: top; }
    .meta td.lbl { background: #EFF4FA; color: #172554; font-weight: bold; width: 16%; }
    .meta td.lbl2 { background: #EFF4FA; color: #172554; font-weight: bold; width: 14%; }
    .meta td.val { width: 35%; }

    /* Items */
    .items { margin-top: 22px; table-layout: fixed; }
    .items th { background: #1E3A8A; color: #FFFFFF; font-weight: bold; font-size: 10.8px; padding: 10px 5px;
                border: 1px solid #667085; text-align: center; vertical-align: middle; }
    .items td { border: 1px solid #667085; padding: 9px 5px; text-align: center; vertical-align: middle; height: 34px; }
    .items td.desc { text-align: left; }
    .items tr.total td { background: #E8EEF8; font-weight: bold; height: 26px; padding: 5px 5px; }
    .items tr.total td.total-lbl { text-align: left; }
    .items tr.words td { font-weight: bold; height: 28px; padding: 5px 5px; }
    .items tr.words td.wlbl { background: #EFF4FA; text-align: left; }
    .items tr.words td.wval { text-align: right; }
    .items tr.words td.blank { border: none; background: #FFFFFF; }

    /* Notes & signature */
    .notes { margin: 0 6px; border: 1px solid #4B5563; padding: 6px 8px 8px 8px; font-size: 10px; line-height: 1.5; }
    .notes .notes-title { color: #172554; font-size: 11px; font-weight: bold; margin-bottom: 2px; }
    .notes a { color: #0000FF; }
    .sign-wrap { margin: 2px 12px 0 12px; }
    .sign { border: 1.5px solid #4B5563; }
    .sign td { padding: 10px 8px; height: 52px; vertical-align: middle; }
    .sign td.left { width: 50%; border-right: 1.5px solid #4B5563; font-size: 11px; }
    .sign td.right { text-align: right; font-weight: bold; font-size: 11px; line-height: 1.5; }
</style>
</head>
<body>

<div class="inset">
    <table class="hdr">
        <tr>
            <td class="logo-cell">{{#if invoice_logo_url}}<img src="{{invoice_logo_url}}" alt="{{institute_name}}"/>{{/if}}</td>
            <td class="org-cell">
                <div>{{institute_name}}</div>
                {{#if institute_legal_name}}<div>({{institute_legal_name}})</div>{{/if}}
                {{#if institute_address}}<div>{{institute_address}}</div>{{/if}}
                {{#if institute_pin_code}}<div>PIN Code: {{institute_pin_code}}</div>{{/if}}
                <div>{{#if institute_contact}}Phone: {{institute_contact}}&#160;&#160;&#160;{{/if}}{{#if institute_email}}Email: {{institute_email}}{{/if}}</div>
                {{#if institute_website}}<div>Website: {{institute_website}}</div>{{/if}}
                {{#if tax_registration_number}}<div>GSTIN: {{tax_registration_number}}</div>{{/if}}
            </td>
        </tr>
    </table>

    <div class="title">TAX INVOICE</div>

    <table class="meta">
        <tr>
            <td class="lbl">Student /<br/>Customer Name:</td>
            <td class="val">{{user_name}}</td>
            <td class="lbl2">Invoice Date:</td>
            <td class="val">{{invoice_date}}</td>
        </tr>
        <tr>
            <td class="lbl">E-mail:</td>
            <td class="val">{{user_email}}</td>
            <td class="lbl2">Invoice No.:</td>
            <td class="val">{{invoice_number}}</td>
        </tr>
        <tr>
            <td class="lbl">Mobile:</td>
            <td class="val">{{user_mobile}}</td>
            <td class="lbl2">GSTIN:</td>
            <td class="val">{{user_tax_info}}</td>
        </tr>
        <tr>
            <td class="lbl">Billing Address:</td>
            <td class="val">{{user_address}}</td>
            <td class="lbl2">Place of Supply:</td>
            <td class="val">{{place_of_supply}}</td>
        </tr>
    </table>
</div>

<table class="items">
    <colgroup>
        <col style="width: 11.6%"/>
        <col style="width: 28.9%"/>
        <col style="width: 11.5%"/>
        <col style="width: 11.9%"/>
        <col style="width: 11.5%"/>
        <col style="width: 11.5%"/>
        <col style="width: 13.1%"/>
    </colgroup>
    <tr>
        <th>S. No.</th>
        <th>Course / Service Description</th>
        <th>Code</th>
        <th>Taxable<br/>Value ({{currency_symbol}})</th>
        <th>{{tax_component_1_label}} ({{currency_symbol}})</th>
        <th>{{tax_component_2_label}} ({{currency_symbol}})</th>
        <th>Total ({{currency_symbol}})</th>
    </tr>
    <tr>
        <td>1</td>
        <td class="desc">{{invoice_item_description}}</td>
        <td>{{hsn_code}}</td>
        <td>{{subtotal}}</td>
        <td>{{tax_component_1_amount}}</td>
        <td>{{tax_component_2_amount}}</td>
        <td>{{total_amount}}</td>
    </tr>
    <tr>
        <td></td>
        <td></td>
        <td></td>
        <td></td>
        <td>{{#if tax_component_1_rate}}@{{tax_component_1_rate}}%{{/if}}</td>
        <td>{{#if tax_component_2_rate}}@{{tax_component_2_rate}}%{{/if}}</td>
        <td></td>
    </tr>
    <tr>
        <td></td>
        <td></td>
        <td></td>
        <td></td>
        <td></td>
        <td></td>
        <td></td>
    </tr>
    <tr class="total">
        <td class="total-lbl" colspan="3">TOTAL</td>
        <td>{{subtotal}}</td>
        <td>{{tax_component_1_amount}}</td>
        <td>{{tax_component_2_amount}}</td>
        <td>{{total_amount}}</td>
    </tr>
    <tr class="words">
        <td class="wlbl" colspan="3">Invoice Total (In Words)</td>
        <td class="wval" colspan="3">{{amount_in_words}}</td>
        <td class="blank"></td>
    </tr>
</table>

<!-- TERMS_AND_CONDITIONS_BLOCK -->
<div class="notes">
    <div class="notes-title">NOTES &amp; TERMS</div>
    {{terms_and_conditions}}
</div>
<!-- /TERMS_AND_CONDITIONS_BLOCK -->

<div class="sign-wrap">
<table class="sign">
    <tr>
        <td class="left">Customer / Student Signature</td>
        <td class="right">{{#if institute_legal_name}}For {{institute_legal_name}}<br/>{{/if}}Authorised Signatory</td>
    </tr>
</table>
</div>

</body>
</html>
`;
