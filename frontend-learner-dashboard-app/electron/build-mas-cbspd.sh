#!/bin/bash
#
# Mac App Store build script for e-CBSPD (bundle com.cbspd.app, team 569Q6SBYDJ).
# Same steps as build-mas-zoe.sh; see ZOE_MAS_SETUP.md for the traps it works around.
# Outputs dist-mas-cbspd/e-CBSPD-MAS.pkg.

set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
PARENT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"

GREEN='\033[0;32m'; BLUE='\033[0;34m'; YELLOW='\033[1;33m'; RED='\033[0;31m'; NC='\033[0m'

# electron-builder reuses mas.identity as the qualifier for the INSTALLER cert
# lookup, and it is a plain substring match — so it must be the part BOTH certs
# share. Do NOT export CSC_NAME: it is applied globally and breaks that lookup.
TEAM_ID="569Q6SBYDJ"
INSTALLER_IDENTITY=$(security find-identity -v | sed -n "s/.*\"\(3rd Party Mac Developer Installer: .*(${TEAM_ID})\)\".*/\1/p" | head -1)
if [ -z "$INSTALLER_IDENTITY" ]; then echo "No Mac installer certificate for team ${TEAM_ID} in the keychain"; exit 1; fi

cleanup() {
    if [ -f "$SCRIPT_DIR/package.json.bak" ]; then
        mv "$SCRIPT_DIR/package.json.bak" "$SCRIPT_DIR/package.json"
        echo -e "${YELLOW}🔄 Restored original package.json${NC}"
    fi
}
trap cleanup EXIT

echo -e "${BLUE}🚀 Building e-CBSPD — Mac App Store (arm64)${NC}"
echo "━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━"
echo ""

# ── Step 1: frontend, with reader mode ON ────────────────────────────────────
# Guideline 3.1.1 applies to the Mac App Store too, so the store bundle must hide
# commerce exactly like iOS does. VITE_MAC_APP_STORE is read by vite.config.ts as
# a `define` (__MAC_APP_STORE__) — NOT via import.meta.env, which would silently
# compile to false and ship a non-compliant package that looks fine.
# SKIP_FRONTEND=1 reuses an existing ../dist instead of rebuilding it. The vite
# build is the long pole (20+ min on a small machine) and is the step most likely
# to be interrupted, so a retry should not have to repeat it. The two verifiers
# below still run either way — a reused dist gets checked exactly as hard as a
# fresh one, because what matters is what is IN the bundle, not who built it.
cd "$PARENT_DIR"
if [ "${SKIP_FRONTEND:-0}" = "1" ]; then
    if [ ! -f "$PARENT_DIR/dist/index.html" ]; then
        echo -e "${RED}❌ SKIP_FRONTEND=1 but $PARENT_DIR/dist has no index.html.${NC}"
        exit 1
    fi
    echo -e "${YELLOW}⏭  Reusing existing frontend build (SKIP_FRONTEND=1)${NC}"
else
    echo -e "${BLUE}🌐 Building frontend (reader mode ON)...${NC}"
    VITE_MAC_APP_STORE=true VITE_STORE_APP_ID="com.cbspd.app" VITE_ELECTRON_APP_ID="com.cbspd.app" pnpm run build
    echo -e "${GREEN}✅ Frontend built${NC}"
fi
echo ""

# ── Step 2: verify the compliance flag actually compiled in ──────────────────
# The flag fails silently by design, so never trust it — check the built JS.
echo -e "${BLUE}🔎 Verifying reader-mode gate in the compiled bundle...${NC}"
if ! python3 "$SCRIPT_DIR/verify-reader-mode.py" "$PARENT_DIR/dist"; then
    echo -e "${RED}❌ Refusing to build a store package with commerce exposed.${NC}"
    exit 1
fi
echo -e "${GREEN}✅ Reader mode verified${NC}"
echo ""

# ── Step 2b: verify the e-CBSPD flavor actually compiled in ─────────────────────
# @capacitor/app throws on Electron, so __ELECTRON_APP_ID__ is the only thing
# telling the renderer which white-label it is. Miss it and the app resolves
# SSDC Horizon's domain and comes up branded as SSDC. Same silent-failure shape
# as the reader-mode flag, so it gets the same read-the-compiled-JS treatment.
echo -e "${BLUE}🔎 Verifying e-CBSPD flavor in the compiled bundle...${NC}"
if ! python3 "$SCRIPT_DIR/verify-electron-flavor.py" "$PARENT_DIR/dist" "com.cbspd.app"; then
    echo -e "${RED}❌ Refusing to build a e-CBSPD package branded as another institute.${NC}"
    exit 1
fi
echo ""

# ── Step 3: stage the web bundle into the Electron app ──────────────────────
echo -e "${BLUE}📁 Copying frontend build to electron/app...${NC}"
rm -rf "$SCRIPT_DIR/app"
cp -r "$PARENT_DIR/dist" "$SCRIPT_DIR/app"

# Record which OTA bundle version is baked in. electron/src/ota.ts compares this
# against the OTA stream; without it the shell falls back to the Electron package
# version, which is a different numbering space and breaks every comparison.
WEB_VERSION=$(node -p "require('$PARENT_DIR/package.json').version")
echo -n "$WEB_VERSION" > "$SCRIPT_DIR/app/ota-bundle-version.txt"
echo -e "${GREEN}✅ Frontend copied (packaged OTA bundle version: ${WEB_VERSION})${NC}"
echo ""

cd "$SCRIPT_DIR"

# ── Step 4: flavor + OTA identity ───────────────────────────────────────────
# otaAppId is the STORE bundle id, which is what OTA target_app_ids match on, so
# a bundle targeting e-CBSPD reaches the iOS app and this Mac app alike.
echo -e "${BLUE}📝 Writing electron-flavor.json...${NC}"
# The brand is written here in full and the package leaves out build/src/flavors.js and the
# other brands' icons (electron-builder.cbspd-mas.json), so it names no other organisation.
# webOta false: the shared OTA bundle would bring back the payment code and other brands that
# the store build removed (Guideline 2.5.19); this app updates through the Mac App Store.
echo '{"flavor":"cbspd","otaAppId":"com.cbspd.app","appId":"com.cbspd.app","appName":"e-CBSPD","iconBase":"cbspd","webOta":false}' > "$SCRIPT_DIR/electron-flavor.json"
echo -e "${GREEN}✅ Flavor file written${NC}"
echo ""

# ── Step 5: e-CBSPD branding in package.json ────────────────────────────────────
echo -e "${BLUE}📝 Patching package.json for e-CBSPD...${NC}"
cp "$SCRIPT_DIR/package.json" "$SCRIPT_DIR/package.json.bak"
node -e "
const fs = require('fs');
const p = '$SCRIPT_DIR/package.json';
const pkg = JSON.parse(fs.readFileSync(p, 'utf8'));
pkg.name = 'eCBSPD';
pkg.productName = 'e-CBSPD';
pkg.description = 'e-CBSPD learning app';
pkg.author = { name: 'CBS Publishers and Distributors', email: 'support@ecbspd.com' };
fs.writeFileSync(p, JSON.stringify(pkg, null, 2) + '\n');
"
echo -e "${GREEN}✅ package.json patched${NC}"
echo ""

# ── Step 6: node_modules must be a REAL tree, not pnpm symlinks ─────────────
# electron-builder 23.6.0 cannot read pnpm's symlinked layout: it packs the
# top-level entries, silently drops all ~130 transitive deps, and still exits 0.
# The app then dies at first require ("Cannot find module 'clean-stack'") — which
# is exactly what shipped as e-CBSPD (then "e-CBSPD Edtech"). .npmrc pins node-linker=hoisted; this
# reinstalls if someone restored a symlinked tree behind its back.
echo -e "${BLUE}🔗 Checking node_modules layout...${NC}"
if [ -d "$SCRIPT_DIR/node_modules/.pnpm" ] || [ ! -d "$SCRIPT_DIR/node_modules" ]; then
    echo -e "${YELLOW}   pnpm symlink tree (or none) found — reinstalling hoisted...${NC}"
    rm -rf "$SCRIPT_DIR/node_modules"
    (cd "$SCRIPT_DIR" && npm install)   # package-lock.json, same as CI
fi
if [ ! -d "$SCRIPT_DIR/node_modules/clean-stack" ]; then
    echo -e "${RED}❌ node_modules is still not hoisted (no top-level clean-stack).${NC}"
    echo -e "${RED}   Refusing to build — the package would crash on launch.${NC}"
    exit 1
fi
echo -e "${GREEN}✅ node_modules is a real, hoisted tree${NC}"
echo ""

# ── Step 7: clean + compile the Electron main process ───────────────────────
echo -e "${BLUE}🧹 Cleaning previous MAS builds...${NC}"
rm -rf dist-mas-cbspd build
echo -e "${BLUE}📝 Compiling Electron TypeScript...${NC}"
npm run build
echo -e "${GREEN}✅ TypeScript compiled${NC}"
echo ""

# ── Step 8: build the signed .app ───────────────────────────────────────────
# electron-builder 23.6.0 exits 0 without ever producing the .pkg, and crashes on
# universal MAS builds — so build the .app here and package it with productbuild
# below. Keep --publish never so nothing is pushed to a release feed.
echo -e "${BLUE}🔨 Building MAS .app (arm64)...${NC}"
npx electron-builder build --mac mas -c ./electron-builder.cbspd-mas.json --publish never
echo ""

APP_PATH=$(find dist-mas-cbspd -maxdepth 2 -name "*.app" -print -quit)
if [ -z "$APP_PATH" ]; then
    echo -e "${RED}❌ No .app produced — check the electron-builder output above.${NC}"
    exit 1
fi
echo -e "${GREEN}✅ Signed app: ${APP_PATH}${NC}"
echo ""

# The authoritative check: walk every require() inside the built app.asar and
# resolve it for real. A packaging regression is invisible in the build log, so
# never ship without this passing.
echo -e "${BLUE}🔎 Verifying the packaged app.asar is self-contained...${NC}"
if ! node "$SCRIPT_DIR/verify-asar-deps.js" "$APP_PATH"; then
    echo -e "${RED}❌ Refusing to package an app that cannot start.${NC}"
    exit 1
fi

# ── Step 9: wrap it in an installer package ─────────────────────────────────
PKG_PATH="dist-mas-cbspd/e-CBSPD-MAS.pkg"
echo -e "${BLUE}📦 Building installer package...${NC}"
rm -f "$PKG_PATH"
productbuild --component "$APP_PATH" /Applications --sign "$INSTALLER_IDENTITY" "$PKG_PATH"
echo ""

echo -e "${GREEN}✅ Build complete${NC}"
ls -lh "$PKG_PATH" | awk '{print "   📦 " $9 " (" $5 ")"}'
echo ""
echo "Upload: xcrun altool --upload-app -f \"$PKG_PATH\" -t macos --apiKey <KEY_ID> --apiIssuer <ISSUER_ID>"
