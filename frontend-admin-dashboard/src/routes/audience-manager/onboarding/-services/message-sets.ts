/**
 * Ready-made messages a process can start from. Only a starting point: once saved they are the institute's
 * own words, to change, switch off or remove. The text is in the language families read, not the admin's.
 */
import type { OnboardingStepType } from './onboarding-service';

export type MessageSetId = 'school' | 'college';
export type MessageLanguage = 'en' | 'hi';
export const MESSAGE_SETS: MessageSetId[] = ['school', 'college'];
export const MESSAGE_LANGUAGES: MessageLanguage[] = ['en', 'hi'];

export interface ReadyMessage {
    subject: string;
    body: string;
    /** Days after the step opened, or before an offer runs out. */
    days?: number;
    off?: boolean;
}

export interface ReadySet {
    invites: ReadyMessage[];
    steps: Partial<Record<OnboardingStepType, ReadyMessage[]>>;
    offer: ReadyMessage;
    offerExpiring: ReadyMessage;
    admitted: ReadyMessage;
}

export const INVITE_PACE: Record<MessageSetId, { after: number; every: number }> = {
    school: { after: 2, every: 5 },
    college: { after: 2, every: 4 },
};

const EN_SHARED = {
    form: [
        {
            days: 2,
            subject: 'Your application is not finished',
            body: 'Hello {{name}}, your application to {{institute}} is saved but not finished yet.\n\nContinue where you stopped: {{link}}\n\nIt takes only a few minutes.',
        },
        {
            days: 5,
            subject: 'Finish your application',
            body: 'Hello {{name}}, we have kept your application for {{course}} at {{institute}}.\n\nFinish it here: {{link}}\n\nIf something is unclear, please contact our admissions team.',
        },
    ],
    payment: [
        {
            subject: 'Fee to pay: {{step}}',
            body: 'Hello {{name}}, the next step of your admission at {{institute}} is a payment: {{step}}.\n\nPay here: {{link}}\n\nYou get the receipt after paying.',
        },
        {
            days: 3,
            subject: 'Reminder: {{step}} is not paid yet',
            body: 'Hello {{name}}, we have not received this payment yet: {{step}}, {{institute}}.\n\nPay here: {{link}}\n\nIf you have paid already, please ignore this message.',
        },
    ],
    documents: [
        {
            subject: 'Please send your documents',
            body: 'Hello {{name}}, please send the documents for your admission at {{institute}}.\n\nSee the list and upload here: {{link}}\n\nA clear photo from your phone is enough.',
        },
        {
            days: 3,
            subject: 'Reminder: documents are missing',
            body: 'Hello {{name}}, some documents for your admission at {{institute}} are still missing.\n\nUpload them here: {{link}}\n\nYour admission continues once we have them.',
        },
    ],
};

const HI_SHARED = {
    form: [
        {
            days: 2,
            subject: 'आपका आवेदन अभी अधूरा है',
            body: 'नमस्ते {{name}}, {{institute}} के लिए आपका आवेदन सेव है, पर अभी पूरा नहीं हुआ है।\n\nजहाँ छोड़ा था वहीं से आगे भरें: {{link}}\n\nइसमें बस कुछ मिनट लगेंगे।',
        },
        {
            days: 5,
            subject: 'अपना आवेदन पूरा करें',
            body: 'नमस्ते {{name}}, {{institute}} में {{course}} के लिए आपका आवेदन हमारे पास सेव है।\n\nयहाँ पूरा करें: {{link}}\n\nकोई बात समझ न आए तो हमारी एडमिशन टीम से संपर्क करें।',
        },
    ],
    payment: [
        {
            subject: 'फ़ीस जमा करें: {{step}}',
            body: 'नमस्ते {{name}}, {{institute}} में एडमिशन का अगला चरण भुगतान है: {{step}}।\n\nयहाँ भुगतान करें: {{link}}\n\nभुगतान के बाद आपको रसीद मिल जाएगी।',
        },
        {
            days: 3,
            subject: 'याद दिलाना: {{step}} का भुगतान बाकी है',
            body: 'नमस्ते {{name}}, यह भुगतान हमें अभी नहीं मिला है: {{step}}, {{institute}}।\n\nयहाँ भुगतान करें: {{link}}\n\nअगर आप भुगतान कर चुके हैं, तो इस संदेश को अनदेखा करें।',
        },
    ],
    documents: [
        {
            subject: 'कृपया अपने दस्तावेज़ भेजें',
            body: 'नमस्ते {{name}}, {{institute}} में एडमिशन के लिए कृपया दस्तावेज़ भेजें।\n\nसूची देखें और यहाँ अपलोड करें: {{link}}\n\nफ़ोन से ली गई साफ़ फ़ोटो भी चलेगी।',
        },
        {
            days: 3,
            subject: 'याद दिलाना: दस्तावेज़ बाकी हैं',
            body: 'नमस्ते {{name}}, {{institute}} में एडमिशन के लिए कुछ दस्तावेज़ अभी बाकी हैं।\n\nयहाँ अपलोड करें: {{link}}\n\nदस्तावेज़ मिलते ही एडमिशन आगे बढ़ेगा।',
        },
    ],
};

const TEXTS: Record<MessageLanguage, Record<MessageSetId, ReadySet>> = {
    en: {
        school: {
            invites: [
                {
                    subject: 'Admissions are open at {{institute}}',
                    body: 'Hello {{name}}, thank you for your interest in {{institute}}. Applications for {{intake}} are open.\n\nApply for your child from your phone: {{link}}\n\nIt takes a few minutes, and you can stop and continue later.',
                },
                {
                    subject: 'Your application to {{institute}}',
                    body: 'Hello {{name}}, you asked about {{course}} at {{institute}}.\n\nYou can start the application here: {{link}}\n\nWould you like to see the school first? Please call us and we will fix a time.',
                },
                {
                    subject: 'Last date to apply: {{last_date}}',
                    body: 'Hello {{name}}, this is a reminder about admission to {{institute}}, {{intake}}. Last date to apply: {{last_date}}.\n\nApply here: {{link}}\n\nIf you need help with the form, please contact our admissions team.',
                },
            ],
            steps: {
                FORM: EN_SHARED.form,
                PAYMENT: EN_SHARED.payment,
                DOCUMENTS: EN_SHARED.documents,
                EXAM: [
                    {
                        off: true,
                        subject: 'Next step: {{step}}',
                        body: 'Hello {{name}}, the next step of the admission at {{institute}} is: {{step}}.\n\nSee the details here: {{link}}\n\nPlease contact us if you have a question.',
                    },
                ],
                INTERVIEW: [
                    {
                        subject: 'We would like to meet you: {{step}}',
                        body: 'Hello {{name}}, the next step of the admission at {{institute}} is a meeting: {{step}}.\n\nSee the details here: {{link}}\n\nWe look forward to meeting you and your child.',
                    },
                ],
            },
            offer: {
                subject: 'A seat is offered at {{institute}}',
                body: 'Hello {{name}}, good news: {{institute}} has offered a seat in {{course}}. Please answer by: {{last_date}}.\n\nAccept the seat here: {{link}}\n\nWe look forward to welcoming your child.',
            },
            offerExpiring: {
                days: 2,
                subject: 'Please answer by {{last_date}}',
                body: 'Hello {{name}}, the seat in {{course}} at {{institute}} is kept for you until {{last_date}}.\n\nAccept it here: {{link}}\n\nAfter that day the seat may go to another child.',
            },
            admitted: {
                subject: 'Welcome to {{institute}}',
                body: 'Hello {{name}}, the admission to {{institute}} is complete. Welcome!\n\nSee everything in one place: {{link}}\n\nWe are happy to have you with us.',
            },
        },
        college: {
            invites: [
                {
                    subject: 'Your application to {{institute}} is open',
                    body: 'Hello {{name}}, thank you for your interest in {{institute}}. Applications for {{intake}} are open.\n\nApply for {{course}} here: {{link}}\n\nIt takes a few minutes, and you can stop and continue later.',
                },
                {
                    subject: 'Thinking about {{course}}?',
                    body: 'Hello {{name}}, are you still thinking about {{course}} at {{institute}}?\n\nSee the courses you can choose and apply here: {{link}}\n\nOur admissions team can answer your questions about the courses and fees.',
                },
                {
                    subject: 'Last date to apply: {{last_date}}',
                    body: 'Hello {{name}}, this is a reminder about admission to {{institute}}, {{intake}}. Last date to apply: {{last_date}}.\n\nApply here: {{link}}\n\nApplying early leaves you time for the next steps.',
                },
                {
                    subject: 'Do you need help with your application?',
                    body: 'Hello {{name}}, you have not applied to {{institute}} yet. Can we help?\n\nThis is still your link to apply: {{link}}\n\nIf something is holding you back, please contact our admissions team.',
                },
            ],
            steps: {
                FORM: EN_SHARED.form,
                PAYMENT: EN_SHARED.payment,
                DOCUMENTS: EN_SHARED.documents,
                EXAM: [
                    {
                        subject: 'Next step: {{step}}',
                        body: 'Hello {{name}}, the next step of your admission at {{institute}} is: {{step}}.\n\nSee the details here: {{link}}\n\nWe wish you all the best.',
                    },
                ],
                INTERVIEW: [
                    {
                        off: true,
                        subject: 'Next step: {{step}}',
                        body: 'Hello {{name}}, the next step of your admission at {{institute}} is: {{step}}.\n\nSee the details here: {{link}}\n\nWe look forward to meeting you.',
                    },
                ],
            },
            offer: {
                subject: 'You have an offer from {{institute}}',
                body: 'Hello {{name}}, congratulations! {{institute}} has offered you a seat in {{course}}. Please answer by: {{last_date}}.\n\nAccept your seat here: {{link}}\n\nWe look forward to having you with us.',
            },
            offerExpiring: {
                days: 2,
                subject: 'Your offer ends on {{last_date}}',
                body: 'Hello {{name}}, your seat in {{course}} at {{institute}} is kept for you until {{last_date}}.\n\nAccept it here: {{link}}\n\nAfter that day the seat may go to someone else.',
            },
            admitted: {
                subject: 'Welcome to {{institute}}',
                body: 'Hello {{name}}, your admission to {{institute}} is complete. Welcome!\n\nSee everything in one place: {{link}}\n\nWe are happy to have you with us.',
            },
        },
    },
    hi: {
        school: {
            invites: [
                {
                    subject: '{{institute}} में एडमिशन शुरू हैं',
                    body: 'नमस्ते {{name}}, {{institute}} में रुचि दिखाने के लिए धन्यवाद। {{intake}} के लिए आवेदन शुरू हैं।\n\nअपने बच्चे के लिए फ़ोन से ही आवेदन करें: {{link}}\n\nइसमें कुछ मिनट लगेंगे। बीच में रुककर बाद में भी पूरा कर सकते हैं।',
                },
                {
                    subject: '{{institute}} के लिए आपका आवेदन',
                    body: 'नमस्ते {{name}}, आपने {{institute}} में {{course}} के बारे में पूछा था।\n\nआवेदन यहाँ से शुरू करें: {{link}}\n\nपहले स्कूल देखना चाहते हैं? हमें फ़ोन करें, हम समय तय कर देंगे।',
                },
                {
                    subject: 'आवेदन की अंतिम तारीख: {{last_date}}',
                    body: 'नमस्ते {{name}}, यह {{institute}}, {{intake}} में एडमिशन के बारे में याद दिलाने के लिए है। आवेदन की अंतिम तारीख: {{last_date}}।\n\nयहाँ आवेदन करें: {{link}}\n\nफ़ॉर्म भरने में मदद चाहिए तो हमारी एडमिशन टीम से संपर्क करें।',
                },
            ],
            steps: {
                FORM: HI_SHARED.form,
                PAYMENT: HI_SHARED.payment,
                DOCUMENTS: HI_SHARED.documents,
                EXAM: [
                    {
                        off: true,
                        subject: 'अगला चरण: {{step}}',
                        body: 'नमस्ते {{name}}, {{institute}} में एडमिशन का अगला चरण है: {{step}}।\n\nपूरी जानकारी यहाँ देखें: {{link}}\n\nकोई सवाल हो तो हमसे संपर्क करें।',
                    },
                ],
                INTERVIEW: [
                    {
                        subject: 'हम आपसे मिलना चाहते हैं: {{step}}',
                        body: 'नमस्ते {{name}}, {{institute}} में एडमिशन का अगला चरण मुलाकात है: {{step}}।\n\nपूरी जानकारी यहाँ देखें: {{link}}\n\nहमें आपसे और आपके बच्चे से मिलने का इंतज़ार रहेगा।',
                    },
                ],
            },
            offer: {
                subject: '{{institute}} में सीट मिली है',
                body: 'नमस्ते {{name}}, खुशखबरी! {{institute}} में {{course}} के लिए सीट दी गई है। इस तारीख तक जवाब दें: {{last_date}}।\n\nसीट यहाँ स्वीकार करें: {{link}}\n\nहमें आपके बच्चे का इंतज़ार रहेगा।',
            },
            offerExpiring: {
                days: 2,
                subject: 'कृपया {{last_date}} तक जवाब दें',
                body: 'नमस्ते {{name}}, {{institute}} में {{course}} की सीट आपके लिए {{last_date}} तक रखी गई है।\n\nयहाँ स्वीकार करें: {{link}}\n\nइसके बाद सीट किसी और बच्चे को मिल सकती है।',
            },
            admitted: {
                subject: '{{institute}} में आपका स्वागत है',
                body: 'नमस्ते {{name}}, {{institute}} में एडमिशन पूरा हो गया है। आपका स्वागत है!\n\nसारी जानकारी एक जगह देखें: {{link}}\n\nहमें खुशी है कि आप हमारे साथ हैं।',
            },
        },
        college: {
            invites: [
                {
                    subject: '{{institute}} के लिए आवेदन शुरू हैं',
                    body: 'नमस्ते {{name}}, {{institute}} में रुचि दिखाने के लिए धन्यवाद। {{intake}} के लिए आवेदन शुरू हैं।\n\n{{course}} के लिए यहाँ आवेदन करें: {{link}}\n\nइसमें कुछ मिनट लगेंगे। बीच में रुककर बाद में भी पूरा कर सकते हैं।',
                },
                {
                    subject: '{{course}} के बारे में सोच रहे हैं?',
                    body: 'नमस्ते {{name}}, क्या आप अब भी {{institute}} में {{course}} के बारे में सोच रहे हैं?\n\nकोर्स देखें और यहाँ आवेदन करें: {{link}}\n\nकोर्स और फ़ीस से जुड़े सवाल हमारी एडमिशन टीम से पूछ सकते हैं।',
                },
                {
                    subject: 'आवेदन की अंतिम तारीख: {{last_date}}',
                    body: 'नमस्ते {{name}}, यह {{institute}}, {{intake}} में एडमिशन के बारे में याद दिलाने के लिए है। आवेदन की अंतिम तारीख: {{last_date}}।\n\nयहाँ आवेदन करें: {{link}}\n\nजल्दी आवेदन करने से आगे के चरणों के लिए समय मिल जाता है।',
                },
                {
                    subject: 'आवेदन में मदद चाहिए?',
                    body: 'नमस्ते {{name}}, आपने अभी तक {{institute}} में आवेदन नहीं किया है। क्या हम मदद कर सकते हैं?\n\nआवेदन का आपका लिंक यही है: {{link}}\n\nकोई परेशानी हो तो हमारी एडमिशन टीम से संपर्क करें।',
                },
            ],
            steps: {
                FORM: HI_SHARED.form,
                PAYMENT: HI_SHARED.payment,
                DOCUMENTS: HI_SHARED.documents,
                EXAM: [
                    {
                        subject: 'अगला चरण: {{step}}',
                        body: 'नमस्ते {{name}}, {{institute}} में आपके एडमिशन का अगला चरण है: {{step}}।\n\nपूरी जानकारी यहाँ देखें: {{link}}\n\nआपको शुभकामनाएँ।',
                    },
                ],
                INTERVIEW: [
                    {
                        off: true,
                        subject: 'अगला चरण: {{step}}',
                        body: 'नमस्ते {{name}}, {{institute}} में आपके एडमिशन का अगला चरण है: {{step}}।\n\nपूरी जानकारी यहाँ देखें: {{link}}\n\nहमें आपसे मिलने का इंतज़ार रहेगा।',
                    },
                ],
            },
            offer: {
                subject: '{{institute}} से आपको सीट मिली है',
                body: 'नमस्ते {{name}}, बधाई हो! {{institute}} ने आपको {{course}} में सीट दी है। इस तारीख तक जवाब दें: {{last_date}}।\n\nसीट यहाँ स्वीकार करें: {{link}}\n\nहमें आपका इंतज़ार रहेगा।',
            },
            offerExpiring: {
                days: 2,
                subject: 'आपकी सीट {{last_date}} तक है',
                body: 'नमस्ते {{name}}, {{institute}} में {{course}} की सीट आपके लिए {{last_date}} तक रखी गई है।\n\nयहाँ स्वीकार करें: {{link}}\n\nइसके बाद सीट किसी और को मिल सकती है।',
            },
            admitted: {
                subject: '{{institute}} में आपका स्वागत है',
                body: 'नमस्ते {{name}}, {{institute}} में आपका एडमिशन पूरा हो गया है। आपका स्वागत है!\n\nसारी जानकारी एक जगह देखें: {{link}}\n\nहमें खुशी है कि आप हमारे साथ हैं।',
            },
        },
    },
};

export const readySet = (set: MessageSetId, language: MessageLanguage) => TEXTS[language][set];
