/**
 * Vacademy media upload — BBB HTML5 plugin entry.
 *
 * Loaded only for institutes that have the feature on (admin_core adds this manifest
 * to the create call). It does something only for a user whose join URL carries a
 * signed token (`userdata-vacademy_media_upload`), which moderators alone get.
 *
 * Moderators also get "Add blank whiteboard" in the presentation upload window; that
 * one needs no token, because it goes through BBB's own upload.
 */
import * as React from "react";
import { useEffect, useRef } from "react";
import * as ReactDOM from "react-dom/client";
import { BbbPluginSdk, type PluginApi } from "bigbluebutton-html-plugin-sdk";
import { attachMediaUpload } from "./panel";
import { attachBlankWhiteboard } from "./whiteboard";
import type { UploadAccess } from "./upload";

/** Nothing this plugin does may reach BBB: a failure only hides the upload button. */
class Contained extends React.Component<{ children: React.ReactNode }, { failed: boolean }> {
  state = { failed: false };
  static getDerivedStateFromError() {
    return { failed: true };
  }
  componentDidCatch(error: unknown) {
    console.warn("[media-upload] disabled after an error", error);
  }
  render() {
    return this.state.failed ? null : this.props.children;
  }
}

interface MetadataRow {
  parameter: string;
  value: string;
}
interface MetadataResult {
  user_metadata: MetadataRow[];
}

// The root `user_metadata` list: this user's own join `userdata-*` params.
const METADATA_SUBSCRIPTION = `subscription VacademyMediaUploadMetadata {
  user_metadata {
    parameter
    value
  }
}`;

const readParam = (rows: unknown, name: string): string | null => {
  if (!Array.isArray(rows)) return null;
  const row = rows.find((r: MetadataRow | null) => r && r.parameter === name) as MetadataRow | undefined;
  return typeof row?.value === "string" ? row.value : null;
};

const TOKEN_PARAM = "vacademy_media_upload";
const URL_PARAM = "vacademy_media_upload_url";

/**
 * Learners stop here: only a moderator goes on to subscribe to anything, so a large
 * class adds no queries on the meeting server for this plugin.
 */
function ModeratorGate({ uuid, pluginName }: { uuid: string; pluginName: string }) {
  BbbPluginSdk.initialize(uuid);
  const pluginApi: PluginApi = BbbPluginSdk.getPluginApi(uuid, pluginName);

  const currentUser = pluginApi.useCurrentUser?.();
  // Latched, so a reconnect briefly returning no user does not cancel an upload.
  const seenModerator = useRef(false);
  if (currentUser?.data?.role === "MODERATOR") seenModerator.current = true;

  return seenModerator.current ? <MediaUploadPlugin pluginApi={pluginApi} /> : null;
}

function MediaUploadPlugin({ pluginApi }: { pluginApi: PluginApi }) {
  const metadata = pluginApi.useCustomSubscription?.<MetadataResult>(METADATA_SUBSCRIPTION);
  const shouldUnmount = pluginApi.useShouldUnmountPlugin?.() ?? false;

  const rows = metadata?.data?.user_metadata;
  const token = readParam(rows, TOKEN_PARAM);
  const baseUrl = readParam(rows, URL_PARAM);

  // Latched so a GraphQL reconnect briefly returning no data does not cancel an upload.
  const access = useRef<UploadAccess | null>(null);
  if (!access.current && token && baseUrl && /^https:\/\//.test(baseUrl)) {
    access.current = { token, baseUrl };
  }
  const active = !shouldUnmount ? access.current : null;

  useEffect(() => {
    if (shouldUnmount) return undefined;
    return attachBlankWhiteboard(document);
  }, [shouldUnmount]);

  useEffect(() => {
    if (!active) return undefined;
    return attachMediaUpload(document, active);
  }, [active]);

  return null;
}

const uuid = document.currentScript?.getAttribute("uuid");
const pluginName = document.currentScript?.getAttribute("pluginName") || "VacademyMediaUpload";
// Only ever run as a BBB plugin: without BBB's uuid there is no plugin API to talk to.
if (uuid) {
  try {
    let mount = document.getElementById(uuid);
    if (!mount) {
      mount = document.createElement("div");
      mount.id = uuid;
      document.body.appendChild(mount);
    }
    ReactDOM.createRoot(mount).render(
      <Contained>
        <ModeratorGate uuid={uuid} pluginName={pluginName} />
      </Contained>
    );
  } catch (error) {
    console.warn("[media-upload] could not mount", error);
  }
}
