import { useMemo } from "react";
import katex from "katex";
import "katex/dist/katex.min.css";
import { cn } from "@/lib/utils";
import { sanitizeContentHtml } from "@/lib/sanitize-content-html";

interface QuestionHtmlContentProps {
  html: string;
  className?: string;
  inline?: boolean;
  /**
   * Treat `$…$` / `$$…$$` as LaTeX (default true). Turn off for money-heavy
   * text such as accounting scenarios, where "$3,200 … $1,100" would otherwise
   * be typeset as one italic formula. `\(…\)`, `\[…\]` and math spans still render.
   */
  dollarMath?: boolean;
}

/**
 * Tables written in the question editor (data-interpretation stems, options).
 * Tailwind's reset strips table borders and cell padding, so without these a
 * table read as a run of numbers ("the data is all jumbled"). Only borders,
 * padding and spacing: width and alignment stay the browser's (and the
 * page's direction, for right-to-left languages). The cell `p` reset beats a
 * caller's `[&_p]:mb-3`, which would pad every cell.
 */
const TABLE_CLASSES =
  "[&_table]:my-3 [&_table]:border-collapse [&_td]:border [&_td]:border-neutral-200 [&_td]:px-2 [&_td]:py-1 [&_th]:border [&_th]:border-neutral-200 [&_th]:px-2 [&_th]:py-1 [&_td_p]:mb-0 [&_th_p]:mb-0";

const decodeHtml = (input: string): string => {
  const textarea = document.createElement("textarea");
  textarea.innerHTML = input;
  const once = textarea.value || textarea.textContent || "";

  if (
    once.includes("&lt;") ||
    once.includes("&gt;") ||
    once.includes("&amp;")
  ) {
    textarea.innerHTML = once;
    return textarea.value || textarea.textContent || "";
  }

  return once;
};

// A `$…$` pair is maths only when it looks like maths — the same rule the
// admin app uses (frontend-admin-dashboard/src/lib/latex-delimiters.ts), so a
// question reads the same in the admin preview and in the learner's exam.
// Without it, money text such as "were $300,000. At 31 December … were
// $2,000,000" was typeset as one italic formula with its spaces dropped.
//
// The opening `$` must be followed by a non-space, the closing `$` must follow
// a non-space and must not be followed by a digit (so "of$1,000" never closes),
// and the body must carry a LaTeX marker, be a short word-bearing fragment, be
// a bracketed / operator expression, or be a number written tight inside its
// own pair. Money text never closes like that: "$5-$10", "$5,$10" and
// "$5/$10" end on a non-digit or have a digit after the closing `$`.
const LATEX_SIGNAL = /[\\^_{}]/;
const SHORT_MATH_FRAGMENT = /^(?=.{1,30}$).*[a-zA-Z].*$/s;
const NUMERIC_EXPRESSION = /^[([].*[)\]]$|[=+×÷<>≤≥]/;
// `$526$`, `$-1080$`, `$1/2$`, `$0.002$`, `$0,1,2,3,4$`, `$0.000666...$`:
// AI-written options and answers wrap plain numbers like this.
const PURE_NUMBER = /^[-−]?\d(?:[\d.,/]*\d)?(?:\.\.\.)?$/;

const looksLikeMath = (body: string) =>
  PURE_NUMBER.test(body) ||
  LATEX_SIGNAL.test(body) ||
  SHORT_MATH_FRAGMENT.test(body) ||
  NUMERIC_EXPRESSION.test(body);

// \[…\] | \(…\) | $$…$$ | $…$ (no space just inside, no digit right after)
const LATEX_PATTERN =
  /(\\\[([\s\S]+?)\\\]|\\\(([\s\S]+?)\\\)|\$\$([\s\S]+?)\$\$|\$(\S|\S[^$\n]*\S)\$(?!\d))/g;
// Same five groups (the replacer reads them by position) but the dollar
// alternatives can never match: `(?!)` always fails.
const LATEX_PATTERN_NO_DOLLAR = /(\\\[([\s\S]+?)\\\]|\\\(([\s\S]+?)\\\)|(?!)()())/g;

const renderLatexDelimiters = (text: string, dollarMath = true): string => {
  const pattern = dollarMath ? LATEX_PATTERN : LATEX_PATTERN_NO_DOLLAR;

  return text.replace(
    pattern,
    (match, _full, bracket, paren, displayDollar, inlineDollar) => {
      if (inlineDollar !== undefined && !looksLikeMath(inlineDollar)) {
        return match;
      }
      const latex = (
        bracket ||
        paren ||
        displayDollar ||
        inlineDollar ||
        ""
      ).trim();
      if (!latex) return match;

      const displayMode = Boolean(bracket || displayDollar);
      try {
        return katex.renderToString(latex, {
          throwOnError: false,
          displayMode,
        });
      } catch {
        return match;
      }
    },
  );
};

const renderHtmlWithMath = (html: string, dollarMath = true): string => {
  if (!html) return "";

  const decoded = html.includes("&lt;") ? decodeHtml(html) : html;

  try {
    const parser = new DOMParser();
    const doc = parser.parseFromString(decoded, "text/html");

    doc.querySelectorAll("script").forEach((node) => node.remove());

    const mathNodes = doc.querySelectorAll(
      "span.math-inline, span.math-display, div.math-display, span[data-latex], div[data-latex], span[latex], div[latex]",
    );

    mathNodes.forEach((node) => {
      const element = node as HTMLElement;
      const latex =
        element.getAttribute("data-latex") ||
        element.getAttribute("latex") ||
        element.textContent ||
        "";

      if (!latex.trim()) return;

      const displayMode =
        element.classList.contains("math-display") ||
        element.tagName.toLowerCase() === "div";

      try {
        element.innerHTML = katex.renderToString(latex.trim(), {
          throwOnError: false,
          displayMode,
        });
      } catch {
        // Keep original content if KaTeX rendering fails.
      }
    });

    const walker = doc.createTreeWalker(doc.body, NodeFilter.SHOW_TEXT);
    const textNodes: Text[] = [];

    let currentNode = walker.nextNode();
    while (currentNode) {
      if (currentNode.nodeType === Node.TEXT_NODE) {
        textNodes.push(currentNode as Text);
      }
      currentNode = walker.nextNode();
    }

    textNodes.forEach((textNode) => {
      const value = textNode.nodeValue || "";
      if (
        !((dollarMath && value.includes("$")) || value.includes("\\(") || value.includes("\\["))
      ) {
        return;
      }

      const rendered = renderLatexDelimiters(value, dollarMath);
      if (rendered === value) return;

      const span = doc.createElement("span");
      span.innerHTML = rendered;
      textNode.replaceWith(span);
    });

    return doc.body.innerHTML;
  } catch {
    return decoded;
  }
};

export function QuestionHtmlContent({
  html,
  className = "",
  inline = false,
  dollarMath = true,
}: QuestionHtmlContentProps) {
  const renderedHtml = useMemo(
    () => sanitizeContentHtml(renderHtmlWithMath(html, dollarMath)),
    [html, dollarMath],
  );

  if (inline) {
    return (
      <span
        className={cn(TABLE_CLASSES, className)}
        dangerouslySetInnerHTML={{ __html: renderedHtml }}
      />
    );
  }

  return (
    <div
      className={cn(TABLE_CLASSES, className)}
      dangerouslySetInnerHTML={{ __html: renderedHtml }}
    />
  );
}
