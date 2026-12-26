import { cn } from "@/lib/utils";
import { Button } from "@/components/ui/button";
import { MyButtonProps } from "./utils/types/button-types";

// Button Variants Configuration
const myButtonVariants = {
  base: "font-normal shadow-none disabled:cursor-not-allowed transition duration-fast ease-out-soft active:scale-[0.98] disabled:active:scale-100 text-subtitle font-semibold",
  types: {
    primary:
      "bg-primary-500 !text-neutral-50 font-semibold hover:bg-primary-400 active:bg-primary-300 disabled:bg-primary-200",
    secondary:
      "bg-white font-regular border-neutral-300 border !text-neutral-600 hover:border-primary-300 hover:bg-primary-50/50 active:border-primary-500 active:bg-primary-50/50 disabled:text-neutral-400 disabled:bg-white disabled:border-neutral-200",
    // Play: the label takes the institute colour in the shade that reads on
    // white (the raw colour is often too pale for text).
    text: "shadow-none bg-transparent text-primary-500 disabled:text-neutral-300 disabled:bg-transparent [.ui-play_&]:font-bold [.ui-play_&]:text-play-brand-ink [.ui-play_&]:disabled:text-play-ink/40",
  },
  textStyles: {
    large: "text-subtitle font-regular",
    medium: "text-body font-regular",
    small: "text-caption font-regular",
  },
  scales: {
    default: {
      large: "min-w-60 h-10 px-4 text-subtitle ",
      medium: "min-w-36 h-9 px-3 text-body ",
      small: "min-w-20 h-6 px-2 text-caption",
    },
    icon: {
      large: "w-10 h-10 !p-0",
      medium: "w-9 h-9 !p-0",
      small: "w-6 h-6 !p-0",
    },
    floating: {
      large: "w-24 h-24 rounded-full",
      medium: "w-14 h-14 rounded-full",
      small: "w-10 h-10 rounded-full",
    },
    extendedFloating: {
      large: "w-24 h-24 rounded-full",
      medium: "w-24 h-14 rounded-full px-4",
      small: "w-20 h-10 rounded-full px-3",
    },
  },
} as const;

// Play skin — the quiet button is still something you press: white, the Play
// hairline, a neutral lip that goes away on press, label in the institute ink.
// (The filled button gets its Play fill and lip from play-theme.css.)
const PLAY_SECONDARY =
  "[.ui-play_&]:border-play-line [.ui-play_&]:font-bold [.ui-play_&]:!text-play-brand-ink [.ui-play_&]:shadow-play-lip-sm [.ui-play_&]:hover:border-play-line [.ui-play_&]:hover:bg-play-brand-soft [.ui-play_&]:active:translate-y-0.5 [.ui-play_&]:active:shadow-none [.ui-play_&]:disabled:!text-play-ink/40 [.ui-play_&]:disabled:shadow-none";

const playSecondaryClasses = (className?: string): string => {
  // A caller that removed the border wants a bare text-like button: no lip.
  if (/(^|\s)!?border-(none|0)(\s|$)/.test(className ?? "")) return "";
  // A caller that chose its own corners (e.g. a pill) keeps them.
  return /(^|\s)rounded-/.test(className ?? "")
    ? PLAY_SECONDARY
    : `${PLAY_SECONDARY} [.ui-play_&]:rounded-play-btn`;
};

// Corporate skin — labels at 14px medium weight (the shared type scale makes
// "body" 16px here, which reads oversized on a business screen); the quiet
// button is white with the same edge and contact shadow as a card.
const CORP_LABEL = "corp:text-sm corp:font-medium";
const CORP_SECONDARY =
  "corp:border-border corp:!text-foreground corp:shadow-xs corp:hover:border-border corp:hover:bg-muted corp:active:border-border corp:active:bg-muted";

// Default look (no skin picked). A filled button that is switched off was a
// pale wash of the institute's colour with a white label on it, which could
// not be read; it is now plainly grey. The quiet button takes the card edge
// and contact shadow, and its label is ink.
const DFLT_PRIMARY =
  "dflt:disabled:bg-muted dflt:disabled:!text-muted-foreground dflt:disabled:opacity-100";
const DFLT_SECONDARY =
  "dflt:border-border dflt:!text-foreground dflt:shadow-xs dflt:hover:border-primary-200 dflt:disabled:!text-muted-foreground dflt:disabled:shadow-none";

// Button Component
export const MyButton = ({
  className,
  buttonType = "primary",
  scale = "medium",
  layoutVariant = "default",
  children,
  disable,
  ...props
}: MyButtonProps) => {
  const getButtonClasses = () => {
    // Create an array of classes
    const classes: string[] = [
      myButtonVariants.base,
      myButtonVariants.types[buttonType],
      myButtonVariants.scales[layoutVariant][scale],
    ];

    // Add text-specific styles only for text type buttons
    if (buttonType === "text") {
      classes.push(myButtonVariants.textStyles[scale]);
    }

    // Labelled quiet buttons only; icon and floating shapes stay as they are.
    if (buttonType === "secondary" && layoutVariant === "default") {
      classes.push(playSecondaryClasses(className));
      classes.push(CORP_SECONDARY);
      classes.push(DFLT_SECONDARY);
    }
    if (buttonType === "primary") {
      classes.push(DFLT_PRIMARY);
    }
    if (layoutVariant === "default" && scale !== "small") {
      classes.push(CORP_LABEL);
    }

    return classes.join(" ");
  };

  return (
    <Button
      className={cn(getButtonClasses(), className)}
      disabled={disable}
      {...props}
    >
      {children}
    </Button>
  );
};

// Usage Examples:
/*
// Primary button
<MyButton 
    buttonType="primary" 
    scale="large" 
    layoutVariant="default"
    onClick={() => console.log('clicked')}
>
    Click Me
</MyButton>

// Text variant
<MyButton 
    buttonType="text" 
    scale="medium"
>
    Text Button
</MyButton>

// Icon button
<MyButton 
    layoutVariant="icon" 
    scale="small"
>
    <IconComponent />
</MyButton>
*/
