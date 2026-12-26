import { useState, useEffect } from "react";
import { isDefaultLook } from "@/lib/app-skin";

/**
 * Returns true when the default look is active: the institute has picked no
 * skin, so <html> carries no ui-* skin class. Mirrors use-corporate-theme.ts.
 *
 * Prefer `dflt:` class variants for anything that is purely visual. Reach for
 * this hook only when the default look needs different MARKUP or a different
 * arrangement, which no stylesheet can give.
 */
export function useDefaultTheme(): boolean {
  const [isDefault, setIsDefault] = useState(() => isDefaultLook(document.documentElement));

  useEffect(() => {
    const root = document.documentElement;
    const observer = new MutationObserver(() => setIsDefault(isDefaultLook(root)));
    observer.observe(root, { attributes: true, attributeFilter: ["class"] });
    setIsDefault(isDefaultLook(root));
    return () => observer.disconnect();
  }, []);

  return isDefault;
}
