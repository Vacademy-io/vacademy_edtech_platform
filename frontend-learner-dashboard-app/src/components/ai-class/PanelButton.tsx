import { MyButton } from "@/components/design-system/button";
import type { MyButtonProps } from "@/components/design-system/utils/types/button-types";
import { cn } from "@/lib/utils";

/**
 * A button for a place that can be narrow, such as the panel beside a meeting:
 * a label that is longer than its row takes a second line, in whichever
 * language, where the shared button would be cut off. And a quiet one can be
 * read under the pointer, where the shared one fills with the colour of its label.
 */
export const PanelButton: React.FC<MyButtonProps> = ({ layoutVariant = "default", scale, buttonType, className, ...props }) => (
  <MyButton
    {...props}
    scale={scale}
    buttonType={buttonType}
    layoutVariant={layoutVariant}
    className={cn(
      layoutVariant === "default" && cn("h-auto max-w-full whitespace-normal py-2", scale === "large" && "min-w-0"),
      buttonType === "text" && "hover:bg-primary-50",
      className,
    )}
  />
);
