import { VideoCameraSlash } from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";

import { MyButton } from "@/components/design-system/button";

import type { OwnCamera } from "./use-own-camera";

/** The class asks for a camera and this device has none open: the assistant is asked to let them in. */
export const CameraNeeded: React.FC<{ camera: OwnCamera; onLeave(): void }> = ({ camera, onLeave }) => {
  const { t } = useTranslation("aiClass");
  return (
    <main className="flex h-full items-center justify-center overflow-y-auto bg-canvas p-4 pt-safe pb-safe">
      <div role="status" className="flex w-full max-w-lg flex-col items-center gap-6 rounded-2xl border border-border bg-card p-6 text-center shadow-md sm:p-10">
        <span className="grid size-16 place-items-center rounded-full bg-muted text-foreground">
          <VideoCameraSlash size={30} aria-hidden="true" />
        </span>
        <div className="flex flex-col gap-2">
          <h1 className="text-balance text-h2 text-foreground">{t("camera.needed")}</h1>
          <p className="text-subtitle text-muted-foreground">{t("camera.neededBody")}</p>
        </div>
        <div className="flex flex-col gap-2">
          {camera.supported && (
            <MyButton type="button" scale="large" onClick={camera.turnOn}>
              {t("camera.again")}
            </MyButton>
          )}
          <MyButton type="button" buttonType="text" className="min-h-11" onClick={onLeave}>
            {t("leave.action")}
          </MyButton>
        </div>
      </div>
    </main>
  );
};
