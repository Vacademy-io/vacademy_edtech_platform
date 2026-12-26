// @vitest-environment jsdom
/** What the pre-built first screen changes in the page around it, so that it can paint at once. */
import { describe, expect, it } from "vitest";
import { injectFirstScreen, renderFirstScreen } from "./catalogue-first-screen";

describe("a first screen that needs no other file", () => {
    const HTML =
        '<html><head><link\n rel="stylesheet"\n href="https://fonts.googleapis.com/css2?family=A"/>' +
        '<script src="/vendor/jquery.min.js"></script><script type="module" src="/assets/index-1.js"></script>' +
        '<link rel="stylesheet" href="/assets/index-1.css"></head><body><div id="root"></div></body></html>';
    const screen = { head: "<i></i>", body: "<b></b>", selfContained: true };

    it("lets nothing hold up the paint, keeps jQuery before the app, and hides the app until it is styled", () => {
        const doc = new DOMParser().parseFromString(injectFirstScreen(HTML, screen), "text/html");
        expect(doc.querySelectorAll('link[rel="stylesheet"]')).toHaveLength(0);
        expect(doc.querySelectorAll('link[rel="preload"][as="style"]')).toHaveLength(2);
        const [jquery, app] = [...doc.querySelectorAll("script[src]")];
        expect([jquery.getAttribute("src"), jquery.hasAttribute("defer")]).toEqual(["/vendor/jquery.min.js", true]);
        expect(app.getAttribute("type")).toBe("module");
        expect(doc.head.innerHTML).toContain("html[data-vac-css] #root{visibility:hidden}");
    });

    it("shows the app when its stylesheet is in, or could not be loaded", () => {
        for (const outcome of ["load", "error"]) {
            document.documentElement.setAttribute("data-vac-css", "");
            const doc = new DOMParser().parseFromString(injectFirstScreen(HTML, screen), "text/html");
            const link = doc.querySelector<HTMLLinkElement>('link[href="/assets/index-1.css"]')!;
            // Attribute handlers do not run in a parsed document: run their text as the browser would.
            const fire = (type: string) => new Function(link.getAttribute(`on${type}`)!).call(link);
            fire(outcome);
            expect([link.rel, document.documentElement.hasAttribute("data-vac-css")]).toEqual(["stylesheet", true]);
            fire(outcome);
            expect(document.documentElement.hasAttribute("data-vac-css")).toBe(false);
        }
    });

    it("leaves the page's own files alone for a copy that still needs its font, or an unknown build", () => {
        expect(injectFirstScreen(HTML, { head: "", body: "" })).toBe(HTML);
        const noAppSheet = HTML.replace("/assets/index-1.css", "/other.css");
        expect(injectFirstScreen(noAppSheet, { head: "", body: "", selfContained: true })).toBe(noAppSheet);
    });
});

describe("showing a copy that carries its own fonts", () => {
    const source = {
        logo: "https://cdn.example/logo.png", title: "Main", background: "#000", barBackground: "#000", foreground: "#fff",
        pageColor: "", html: "<p>Hi</p>", css: "", bodyFont: "Inter", headingFont: null, text: "Hi",
    };
    const open = (fontsReady: Promise<unknown>) => {
        const { body } = renderFirstScreen(source, { css: "", preload: [], embedded: true });
        document.body.innerHTML = `${body}<div id="root"></div>`;
        Object.defineProperty(document, "fonts", {
            configurable: true,
            value: { forEach: (cb: (f: unknown) => void) => cb({ load: () => fontsReady }) },
        });
        Object.defineProperty(document.querySelector("img")!, "complete", { configurable: true, value: false });
        // innerHTML does not run scripts. The copy's own removal is covered elsewhere, and
        // jsdom has no declarative shadow DOM, where it would remove the copy at once.
        const script = document.querySelector("#vac-first-screen + script")!.textContent!;
        new Function(script.slice(0, script.indexOf("})();") + 5))();
        return document.getElementById("vac-first-screen")!;
    };

    it("waits for its font, and its title for the logo", async () => {
        let ready = () => {};
        const copy = open(new Promise<void>((resolve) => (ready = resolve)));
        const title = copy.querySelector<HTMLElement>(".vac-fs-bar span")!;
        expect([copy.style.visibility, title.style.visibility]).toEqual(["hidden", "hidden"]);
        ready();
        await new Promise((r) => setTimeout(r));
        expect(copy.style.visibility).toBe("");
        document.querySelector("img")!.dispatchEvent(new Event("load"));
        expect(title.style.visibility).toBe("");
    });

    it("shows anyway when a font fails", async () => {
        const copy = open(Promise.reject(new Error("no font")));
        await new Promise((r) => setTimeout(r));
        expect(copy.style.visibility).toBe("");
    });
});
