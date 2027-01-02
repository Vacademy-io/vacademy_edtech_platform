// CSV / Excel quiz import, shared by the quiz editor's upload dialog and Quick Add's
// bulk quiz upload. Row errors are translated with the `studyLibraryQuizAddViaCSVDialog`
// namespace, so pass a `t` bound to it.
import * as XLSX from 'xlsx';
import type { TFunction } from 'i18next';
import { UploadQuestionPaperFormType } from '@/routes/assessment/question-papers/-components/QuestionPaperUpload';

const CSV_TEMPLATE_HEADER =
    'question_text,question_type,option_a,option_b,option_c,option_d,correct_answer,explanation';

const CSV_SAMPLE_ROWS = [
    'What is 2 + 2?,MCQS,1,2,4,8,C,2 + 2 equals 4 by basic arithmetic.',
    'Is the Earth flat?,TRUE_FALSE,True,False,,,B,The Earth is an oblate spheroid.',
    'Which planet is closest to the Sun?,MCQS,Venus,Mercury,Mars,Earth,B,Mercury is the closest planet to the Sun.',
    'Which of these are prime numbers?,MCQM,2,3,4,6,"A,B",Both 2 and 3 are prime numbers.',
    'Which are primary colours?,,Red,Green,Blue,Orange,"A,B,C","Red, green and blue are all primary colours."',
];

const EXCEL_TEMPLATE_HEADERS = [
    'question_text',
    'question_type',
    'option_a',
    'option_b',
    'option_c',
    'option_d',
    'correct_answer',
    'explanation',
];

const EXCEL_TEMPLATE_DATA = [
    ['What is 2 + 2?', 'MCQS', '1', '2', '4', '8', 'C', '2 + 2 equals 4 by basic arithmetic.'],
    [
        'Is the Earth flat?',
        'TRUE_FALSE',
        'True',
        'False',
        '',
        '',
        'B',
        'The Earth is an oblate spheroid.',
    ],
    [
        'Which planet is closest to the Sun?',
        'MCQS',
        'Venus',
        'Mercury',
        'Mars',
        'Earth',
        'B',
        'Mercury is the closest planet to the Sun.',
    ],
    [
        'Which of these are prime numbers?',
        'MCQM',
        '2',
        '3',
        '4',
        '6',
        'A,B',
        'Both 2 and 3 are prime numbers.',
    ],
    [
        'Which are primary colours?',
        '',
        'Red',
        'Green',
        'Blue',
        'Orange',
        'A,B,C',
        'Red, green and blue are primary colours.',
    ],
];

const OPTION_HEADER_REGEX = /^option_([a-z])$/;

// correct_answer may list several letters: "A,C" / "A;C" / "A|C" / "A C"
const ANSWER_SEPARATOR_REGEX = /[,;|/\s]+/;

export interface ParseError {
    row: number;
    message: string;
}

export const downloadQuizCsvTemplate = () => {
    const content = [CSV_TEMPLATE_HEADER, ...CSV_SAMPLE_ROWS].join('\n');
    const blob = new Blob([content], { type: 'text/csv;charset=utf-8;' });
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = 'quiz_questions_template.csv';
    link.click();
    URL.revokeObjectURL(url);
};

export const downloadQuizExcelTemplate = () => {
    const ws = XLSX.utils.aoa_to_sheet([EXCEL_TEMPLATE_HEADERS, ...EXCEL_TEMPLATE_DATA]);
    const wb = XLSX.utils.book_new();
    XLSX.utils.book_append_sheet(wb, ws, 'Questions');
    XLSX.writeFile(wb, 'quiz_questions_template.xlsx');
};

const isExcelFile = (file: File): boolean => {
    return file.name.endsWith('.xlsx') || file.name.endsWith('.xls');
};

const parseExcel = async (file: File): Promise<string[][]> => {
    const buffer = await file.arrayBuffer();
    const workbook = XLSX.read(buffer, { type: 'array' });
    const firstSheet = workbook.Sheets[workbook.SheetNames[0]!]!;
    const rows: string[][] = XLSX.utils.sheet_to_json(firstSheet, { header: 1, defval: '' });
    return rows.map((row) => row.map((cell) => String(cell).trim()));
};

// Quote-aware CSV parser — a quoted field may itself contain commas ("A,C" for
// multi-correct answers) or line breaks, so we cannot simply split on ','.
const parseCSVText = (text: string): string[][] => {
    const rows: string[][] = [];
    let row: string[] = [];
    let field = '';
    let inQuotes = false;

    const pushField = () => {
        row.push(field.trim());
        field = '';
    };
    const pushRow = () => {
        pushField();
        if (row.some((c) => c !== '')) rows.push(row);
        row = [];
    };

    for (let i = 0; i < text.length; i++) {
        const ch = text[i]!;

        if (inQuotes) {
            if (ch === '"') {
                if (text[i + 1] === '"') {
                    field += '"'; // escaped quote
                    i++;
                } else {
                    inQuotes = false;
                }
            } else {
                field += ch;
            }
            continue;
        }

        if (ch === '"' && field.trim() === '') {
            inQuotes = true;
            field = '';
        } else if (ch === ',') {
            pushField();
        } else if (ch === '\n') {
            pushRow();
        } else if (ch !== '\r') {
            field += ch;
        }
    }

    if (field !== '' || row.length > 0) pushRow();
    return rows;
};

// Recovery for hand-written CSVs where the multi-answer cell was left unquoted
// (…,option_d,A,C,explanation). The row then has more cells than the header, and the
// surplus cells sitting right after correct_answer are all bare option letters.
const mergeUnquotedAnswerCells = (
    cols: string[],
    headerLength: number,
    correctIdx: number,
    validLetters: string[]
): string[] => {
    const surplus = cols.length - headerLength;
    if (surplus <= 0) return cols;

    const slice = cols.slice(correctIdx, correctIdx + surplus + 1);
    const isBareLetter = (v: string) => validLetters.includes((v || '').trim().toUpperCase());
    if (slice.length !== surplus + 1 || !slice.every(isBareLetter)) return cols;

    return [
        ...cols.slice(0, correctIdx),
        slice.map((v) => v.trim()).join(','),
        ...cols.slice(correctIdx + surplus + 1),
    ];
};

const parseRows = (
    rows: string[][],
    t: TFunction
): { questions: UploadQuestionPaperFormType['questions']; errors: ParseError[] } => {
    const questions: UploadQuestionPaperFormType['questions'] = [];
    const errors: ParseError[] = [];

    if (rows.length === 0) {
        return { questions, errors: [{ row: 0, message: t('errors.fileEmpty') }] };
    }

    const headerRow = rows[0]!.map((h) => h.trim().toLowerCase());
    const headerIndex: Record<string, number> = {};
    headerRow.forEach((h, i) => {
        if (h && headerIndex[h] === undefined) headerIndex[h] = i;
    });

    const qTextIdx = headerIndex['question_text'];
    const qTypeIdx = headerIndex['question_type'];
    const correctIdx = headerIndex['correct_answer'];
    const explIdx = headerIndex['explanation'];

    const missing: string[] = [];
    if (qTextIdx === undefined) missing.push('question_text');
    if (qTypeIdx === undefined) missing.push('question_type');
    if (correctIdx === undefined) missing.push('correct_answer');
    if (missing.length > 0) {
        return {
            questions,
            errors: [
                {
                    row: 1,
                    message: t('errors.missingColumns', { columns: missing.join(', ') }),
                },
            ],
        };
    }

    const optionColumns: { letter: string; index: number }[] = [];
    headerRow.forEach((h, i) => {
        const m = h.match(OPTION_HEADER_REGEX);
        if (m) optionColumns.push({ letter: m[1]!.toUpperCase(), index: i });
    });
    optionColumns.sort((a, b) => a.letter.localeCompare(b.letter));

    if (optionColumns.length === 0) {
        return {
            questions,
            errors: [
                {
                    row: 1,
                    message: t('errors.noOptionColumns'),
                },
            ],
        };
    }

    const validLetters = optionColumns.map((c) => c.letter);
    const correctAnswerMap: Record<string, number> = {};
    validLetters.forEach((letter, i) => {
        correctAnswerMap[letter] = i;
    });

    for (let i = 1; i < rows.length; i++) {
        const rowNum = i + 1; // 1-based for display
        const cols = mergeUnquotedAnswerCells(
            rows[i]!,
            headerRow.length,
            correctIdx!,
            validLetters
        );

        // Skip fully empty rows
        if (cols.every((c) => !c)) continue;

        const questionText = (cols[qTextIdx!] || '').trim();
        const declaredType = (cols[qTypeIdx!] || '').trim().toUpperCase();
        const correctAnswerRaw = (cols[correctIdx!] || '').trim();
        const explanation = explIdx !== undefined ? (cols[explIdx] || '').trim() : '';

        if (!questionText) {
            errors.push({ row: rowNum, message: t('errors.questionTextEmpty') });
            continue;
        }

        // "A,C" (or "A;C" / "A|C" / "A C") means several correct options.
        const answerLetters = [
            ...new Set(
                correctAnswerRaw
                    .split(ANSWER_SEPARATOR_REGEX)
                    .map((token) => token.trim().toUpperCase())
                    .filter(Boolean)
            ),
        ];

        // question_type may be left blank — infer it from how many answers were given.
        // An explicit MCQS with several correct answers is upgraded to MCQM.
        let questionType = declaredType;
        if (!questionType) {
            questionType = answerLetters.length > 1 ? 'MCQM' : 'MCQS';
        } else if (questionType === 'MCQS' && answerLetters.length > 1) {
            questionType = 'MCQM';
        }

        if (questionType !== 'MCQS' && questionType !== 'MCQM' && questionType !== 'TRUE_FALSE') {
            errors.push({
                row: rowNum,
                message: t('errors.unsupportedQuestionType', {
                    type: (cols[qTypeIdx!] || '').trim(),
                }),
            });
            continue;
        }

        if (questionType === 'MCQS' || questionType === 'MCQM') {
            const invalidLetters = answerLetters.filter((l) => correctAnswerMap[l] === undefined);
            if (answerLetters.length === 0 || invalidLetters.length > 0) {
                errors.push({
                    row: rowNum,
                    message: t('errors.invalidCorrectAnswer', {
                        value: correctAnswerRaw,
                        letters: validLetters.join(', '),
                    }),
                });
                continue;
            }

            const answerIndexes = answerLetters
                .map((l) => correctAnswerMap[l]!)
                .sort((a, b) => a - b);

            const rawOptions = optionColumns.map((c) => (cols[c.index] || '').trim());

            const emptyAnswerLetters = answerIndexes
                .filter((idx) => !rawOptions[idx])
                .map((idx) => validLetters[idx]!);
            if (emptyAnswerLetters.length > 0) {
                const emptyColumns = emptyAnswerLetters
                    .map((l) => `option_${l.toLowerCase()}`)
                    .join(', ');
                errors.push({
                    row: rowNum,
                    message: t('errors.referencedOptionsEmpty', {
                        count: emptyAnswerLetters.length,
                        letters: emptyAnswerLetters.join(', '),
                        columns: emptyColumns,
                    }),
                });
                continue;
            }

            const options = rawOptions
                .map((name, idx) => ({ id: '', name, isSelected: answerIndexes.includes(idx) }))
                .filter((opt) => opt.name !== '');

            if (options.length < 2) {
                errors.push({
                    row: rowNum,
                    message: t('errors.needsAtLeastTwoOptions', { questionType }),
                });
                continue;
            }

            // Indexes must be re-derived after empty option columns are dropped.
            const validAnswers = options
                .map((opt, idx) => (opt.isSelected ? idx : -1))
                .filter((idx) => idx >= 0);

            questions.push({
                questionName: questionText,
                questionType,
                questionMark: '1',
                questionPenalty: '0',
                questionDuration: { hrs: '0', min: '0' },
                explanation,
                tags: [],
                canSkip: false,
                validAnswers,
                parentRichTextContent: '',
                subjectiveAnswerText: '',
                decimals: 0,
                numericType: '',
                ...(questionType === 'MCQM'
                    ? { multipleChoiceOptions: options }
                    : { singleChoiceOptions: options }),
            });
        } else {
            // TRUE_FALSE — exactly one answer, no multi-correct upgrade.
            const correctAnswer = answerLetters.length === 1 ? answerLetters[0]! : '';
            if (correctAnswer !== 'A' && correctAnswer !== 'B') {
                errors.push({
                    row: rowNum,
                    message: t('errors.invalidTrueFalseAnswer', { value: correctAnswerRaw }),
                });
                continue;
            }
            const isTrue = correctAnswer === 'A';
            questions.push({
                questionName: questionText,
                questionType: 'TRUE_FALSE',
                questionMark: '1',
                questionPenalty: '0',
                questionDuration: { hrs: '0', min: '0' },
                explanation,
                tags: [],
                canSkip: false,
                validAnswers: [isTrue ? 0 : 1],
                parentRichTextContent: '',
                subjectiveAnswerText: '',
                decimals: 0,
                numericType: '',
                trueFalseOptions: [
                    { id: '', name: 'True', isSelected: isTrue },
                    { id: '', name: 'False', isSelected: !isTrue },
                ],
            });
        }
    }

    return { questions, errors };
};

export const parseQuizFile = async (
    file: File,
    t: TFunction
): Promise<{ questions: UploadQuestionPaperFormType['questions']; errors: ParseError[] }> => {
    const rows = isExcelFile(file) ? await parseExcel(file) : parseCSVText(await file.text());
    return parseRows(rows, t);
};
