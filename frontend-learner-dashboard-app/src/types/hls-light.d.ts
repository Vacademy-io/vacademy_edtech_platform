// The light build has the same API minus captions and alternate audio, and ships no types of its own.
declare module "hls.js/light" {
    export { default } from "hls.js";
    export * from "hls.js";
}
