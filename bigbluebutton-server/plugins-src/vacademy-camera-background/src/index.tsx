/**
 * Vacademy camera background — BBB HTML5 plugin entry.
 *
 * Loaded only for institutes that set a camera background (admin_core adds this manifest to
 * the create call). It acts only for a user whose join URL carries
 * `userdata-vacademy_camera_bg`.
 */
import * as React from "react";
import { useEffect, useRef } from "react";
import * as ReactDOM from "react-dom/client";
import { BbbPluginSdk, type PluginApi } from "bigbluebutton-html-plugin-sdk";
import { attachCameraBackground } from "./enforce";

/** Nothing this plugin does may reach BBB: a failure only leaves the picker as BBB made it. */
class Contained extends React.Component<{ children: React.ReactNode }, { failed: boolean }> {
  state = { failed: false };
  static getDerivedStateFromError() {
    return { failed: true };
  }
  componentDidCatch(error: unknown) {
    console.warn("[camera-background] disabled after an error", error);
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

const METADATA_SUBSCRIPTION = `subscription VacademyCameraBackgroundMetadata {
  user_metadata {
    parameter
    value
  }
}`;

const PARAM = "vacademy_camera_bg";

function CameraBackgroundPlugin({ uuid, pluginName }: { uuid: string; pluginName: string }) {
  BbbPluginSdk.initialize(uuid);
  const pluginApi: PluginApi = BbbPluginSdk.getPluginApi(uuid, pluginName);

  const metadata = pluginApi.useCustomSubscription?.<MetadataResult>(METADATA_SUBSCRIPTION);
  const shouldUnmount = pluginApi.useShouldUnmountPlugin?.() ?? false;

  const rows = metadata?.data?.user_metadata;
  const on = Array.isArray(rows) && rows.some((row) => row && row.parameter === PARAM && row.value === "1");

  // Latched: a GraphQL reconnect that briefly returns no rows must not unlock the picker.
  const latched = useRef(false);
  if (on) latched.current = true;
  const active = latched.current && !shouldUnmount;

  useEffect(() => {
    if (!active) return undefined;
    return attachCameraBackground(document);
  }, [active]);

  return null;
}

const uuid = document.currentScript?.getAttribute("uuid");
const pluginName = document.currentScript?.getAttribute("pluginName") || "VacademyCameraBackground";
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
        <CameraBackgroundPlugin uuid={uuid} pluginName={pluginName} />
      </Contained>
    );
  } catch (error) {
    console.warn("[camera-background] could not mount", error);
  }
}
