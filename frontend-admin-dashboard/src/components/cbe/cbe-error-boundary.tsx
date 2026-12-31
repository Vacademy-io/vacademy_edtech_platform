import { Component, type ErrorInfo, type ReactNode } from "react";
import { MyButton } from "@/components/design-system/button";
import { EmptyState } from '@/components/design-system/empty-state';

type Props = {
  children: ReactNode;
  /** What failed, for the console ("spreadsheet"). */
  label: string;
  /** Shown to the learner; defaults to "The {label} could not be loaded." */
  message?: string;
  retryLabel?: string;
  /** Called before re-rendering the children, e.g. to re-create a failed React.lazy. */
  onRetry?: () => void;
};
type State = { failed: boolean };

/**
 * Catches a failed lazy chunk (offline, stale deploy) or a grid crash so one
 * broken editor does not take the whole test screen down.
 */
export class CbeErrorBoundary extends Component<Props, State> {
  state: State = { failed: false };

  static getDerivedStateFromError(): State {
    return { failed: true };
  }

  componentDidCatch(error: Error, info: ErrorInfo) {
    console.error(`[cbe] ${this.props.label} failed`, error, info.componentStack);
  }

  render() {
    if (!this.state.failed) return this.props.children;
    return (
      <EmptyState
          tone="danger"
          title={this.props.message ?? `The ${this.props.label} could not be loaded.`}
          action={<MyButton type="button" buttonType="text" scale="small" onClick={() => {
                  this.props.onRetry?.();
                  this.setState({ failed: false });
                }}>
                {this.props.retryLabel ?? "Try again"}
              </MyButton>}
          className="h-full min-h-40"
      />
    );
  }
}
