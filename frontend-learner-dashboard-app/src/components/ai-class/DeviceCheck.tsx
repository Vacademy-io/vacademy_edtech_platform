import { useEffect, useId, useRef, useState } from "react";
import { GearSix, Leaf, Microphone, SpeakerHigh, VideoCamera } from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";

import { MyButton } from "@/components/design-system/button";
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from "@/components/ui/dialog";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Switch } from "@/components/ui/switch";
import type { AiClassController } from "@/lib/ai-class/controller";
import { canChooseSpeaker, chooseDevices, looksAway } from "@/lib/ai-class/devices";
import { cn } from "@/lib/utils";

import { playChime } from "./chime";
import { OwnCameraTile } from "./OwnCameraTile";
import { VoiceLevel } from "./SpeakButton";
import { useCameraTest, useDeviceChoice, useDeviceList, useMicTest, type DeviceItem } from "./use-devices";
import type { OwnCamera } from "./use-own-camera";

/** The entry for "whatever the device itself uses": a list entry cannot be empty. */
const OWN = "own";

const Pick: React.FC<{ label: string; items: DeviceItem[]; chosen: string | null; fallback: string; onPick(id: string | null): void }> = ({
  label, items, chosen, fallback, onPick,
}) => {
  const { t } = useTranslation("aiClass");
  const named = items.filter((item) => item.label);
  // One that is not plugged in now is kept as the wish, and the usual one is used meanwhile.
  const value = chosen !== null && named.some((item) => item.id === chosen) ? chosen : OWN;
  if (named.length === 0) return null;
  return (
    <Select value={value} onValueChange={(id) => onPick(id === OWN ? null : id)}>
      <SelectTrigger aria-label={label} className="h-11 min-w-0 text-body">
        <SelectValue />
      </SelectTrigger>
      <SelectContent>
        <SelectItem value={OWN} className="min-h-11">
          {t(fallback)}
        </SelectItem>
        {named.map((item) => (
          <SelectItem key={item.id} value={item.id} className="min-h-11">
            {item.label}
          </SelectItem>
        ))}
      </SelectContent>
    </Select>
  );
};

const Part: React.FC<{ icon: React.ReactNode; title: string; children: React.ReactNode }> = ({ icon, title, children }) => (
  <section className="flex min-w-0 flex-col gap-2 border-t border-border pt-4">
    <h3 className="flex items-center gap-2 text-body font-semibold text-foreground">
      {icon}
      {title}
    </h3>
    {children}
  </section>
);

const Choice: React.FC<{ title: string; hint: string; on: boolean; onChange(on: boolean): void }> = ({ title, hint, on, onChange }) => {
  const about = useId();
  return (
    <div className="flex flex-col gap-1">
      <label className="flex min-h-11 items-center justify-between gap-3 text-body text-foreground">
        {title}
        <Switch checked={on} onCheckedChange={onChange} aria-describedby={about} />
      </label>
      <p id={about} className="text-caption text-muted-foreground">
        {hint}
      </p>
    </div>
  );
};

const Problem: React.FC<{ children: React.ReactNode }> = ({ children }) => (
  <p role="alert" className="rounded-xl bg-warning-50 px-3 py-2 text-body text-foreground">
    {children}
  </p>
);

type CheckController = Pick<AiClassController, "role" | "ownSound" | "unblockSound" | "assist" | "ownTurn">;

/**
 * The parts of the check; only there while it is open, so nothing stays switched on behind it. `own` = the
 * learner's camera as it goes with them into the class: it is shown in place of a try-out.
 */
export const DeviceParts: React.FC<{ controller: CheckController; cameraInUse?: boolean; own?: OwnCamera }> = ({ controller, cameraInUse = false, own }) => {
  const { t } = useTranslation("aiClass");
  const choice = useDeviceChoice();
  const { list, again } = useDeviceList();
  const runs = controller.role === "assistant";
  const sending = controller.assist.floor === "mine" || controller.ownTurn.status === "live";
  const mic = useMicTest(sending ? controller.ownSound() : null, again);
  const camera = useCameraTest(again);
  const [chime, setChime] = useState<"yes" | "no" | null>(null);
  const video = useRef<HTMLVideoElement>(null);
  const { stream } = camera;
  useEffect(() => {
    if (video.current) video.current.srcObject = stream;
  }, [stream]);
  const cameraBusy = own !== undefined || cameraInUse || controller.assist.publishing.camera;

  return (
    <div className="flex min-w-0 flex-col gap-4">
      <Part icon={<SpeakerHigh size={18} aria-hidden="true" />} title={t("devices.speaker")}>
        {canChooseSpeaker() && (
          <Pick label={t("devices.speaker")} items={list.audiooutput} chosen={choice.speakerId} fallback="devices.usualSpeaker" onPick={(speakerId) => chooseDevices({ speakerId })} />
        )}
        <MyButton
          type="button"
          buttonType="secondary"
          className="min-h-11 w-full gap-2"
          onClick={() => {
            void controller.unblockSound();
            void playChime().then((played) => setChime(played ? "yes" : "no"));
          }}
        >
          <SpeakerHigh size={18} />
          {t("lobby.testSound")}
        </MyButton>
        {chime && (
          <p role="status" className="text-caption text-muted-foreground">
            {t(chime === "yes" ? "lobby.soundPlayed" : "devices.noSound")}
          </p>
        )}
      </Part>

      <Part icon={<Microphone size={18} aria-hidden="true" />} title={t("devices.mic")}>
        <Pick label={t("devices.mic")} items={list.audioinput} chosen={choice.micId} fallback="devices.usualMic" onPick={(micId) => chooseDevices({ micId })} />
        {mic.on ? (
          <div className="flex min-h-11 items-center justify-between gap-3 rounded-xl bg-muted px-3">
            <span role="status" className="text-body text-foreground">
              {t(mic.quiet ? "devices.micQuiet" : mic.level > 0 ? "devices.micHeard" : "devices.micSay")}
            </span>
            <VoiceLevel level={mic.level} className="shrink-0" />
          </div>
        ) : (
          <MyButton type="button" buttonType="secondary" onClick={mic.start} className="min-h-11 w-full gap-2">
            <Microphone size={18} />
            {t("devices.micTest")}
          </MyButton>
        )}
        {mic.problem && <Problem>{t(mic.problem === "blocked" ? "devices.micBlocked" : "devices.micNone")}</Problem>}
        {runs && (
          <Choice
            title={t("devices.studio")}
            hint={t("devices.studioHint")}
            on={choice.studioSound}
            onChange={(studioSound) => chooseDevices({ studioSound })}
          />
        )}
      </Part>

      <Part icon={<VideoCamera size={18} aria-hidden="true" />} title={t("devices.camera")}>
        <Pick label={t("devices.camera")} items={list.videoinput} chosen={choice.cameraId} fallback="devices.usualCamera" onPick={(cameraId) => chooseDevices({ cameraId })} />
        {/* It is on the screen behind already; opening it a second time stops it on some phones. */}
        {own && <OwnCameraTile camera={own} />}
        {!cameraBusy &&
          (camera.on ? (
            <div className="aspect-video w-full overflow-hidden rounded-xl border border-border bg-muted">
              <video
                ref={video}
                autoPlay
                muted
                playsInline
                aria-label={t("assist.speak.preview")}
                className={cn("size-full object-contain", !looksAway(stream?.getVideoTracks()[0]) && "-scale-x-100")}
              />
            </div>
          ) : (
            <MyButton type="button" buttonType="secondary" onClick={camera.start} className="min-h-11 w-full gap-2">
              <VideoCamera size={18} />
              {t("devices.cameraTest")}
            </MyButton>
          ))}
        {camera.problem && <Problem>{t(camera.problem === "blocked" ? "devices.cameraBlocked" : "devices.cameraNone")}</Problem>}
        {!own && <p className="text-caption text-muted-foreground">{t(runs ? "assist.speak.previewNote" : "camera.private")}</p>}
      </Part>

      <Part icon={<Leaf size={18} aria-hidden="true" />} title={t("devices.internet")}>
        <Choice title={t("devices.light")} hint={t("devices.lightHint")} on={choice.light} onChange={(light) => chooseDevices({ light })} />
      </Part>
    </div>
  );
};

interface DeviceCheckProps {
  controller: CheckController;
  /** This person's camera is open on this screen already. */
  cameraInUse?: boolean;
  /** Only the sign, for the top row of a class. */
  compact?: boolean;
  className?: string;
}

/**
 * "Do they hear me, and do I hear them?": pick the microphone, the speaker and
 * the camera, try each, and choose the light form for a weak line. Before the
 * class and in the middle of it: a change is followed at once.
 */
export const DeviceCheck: React.FC<DeviceCheckProps> = ({ controller, cameraInUse = false, compact, className }) => {
  const { t } = useTranslation("aiClass");
  const { light } = useDeviceChoice();
  const [open, setOpen] = useState(false);
  const label = compact && light ? "devices.openLight" : "devices.open";
  return (
    <>
      <MyButton
        type="button"
        buttonType={compact ? "secondary" : "text"}
        {...(compact ? { layoutVariant: "icon" as const, "aria-label": t(label), title: t(label) } : {})}
        onClick={() => setOpen(true)}
        className={cn(compact ? "size-11 shrink-0" : "min-h-11 min-w-0 gap-2", className)}
      >
        {compact && light ? <Leaf size={20} weight="fill" className="text-success-600" /> : <GearSix size={compact ? 20 : 18} />}
        {!compact && t(label)}
      </MyButton>
      <Dialog open={open} onOpenChange={setOpen}>
        <DialogContent className="max-h-screen-80 overflow-y-auto">
          <DialogHeader>
            <DialogTitle>{t("devices.title")}</DialogTitle>
            <DialogDescription>{t("devices.body")}</DialogDescription>
          </DialogHeader>
          {open && <DeviceParts controller={controller} cameraInUse={cameraInUse} />}
        </DialogContent>
      </Dialog>
    </>
  );
};
