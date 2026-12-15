#!/bin/bash

# Production Windows build script for M1 World (x64 + x86)
# Sets FLAVOR=m1 for capacitor.config.ts
# Sets VITE_ELECTRON_APP_ID for the frontend flavor resolution

set -e

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"

# Ensure package.json is restored even if the build fails
cleanup() {
    if [ -f "$SCRIPT_DIR/package.json.bak" ]; then
        mv "$SCRIPT_DIR/package.json.bak" "$SCRIPT_DIR/package.json"
        echo "🔄 Restored original package.json"
    fi
}
trap cleanup EXIT

export FLAVOR="m1"
export VITE_ELECTRON_APP_ID="com.m1world.app"

echo "🚀 Building M1 World Windows Electron App (x64 + x86)"
echo "━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━"
echo "   FLAVOR=$FLAVOR"
echo "   VITE_ELECTRON_APP_ID=$VITE_ELECTRON_APP_ID"
echo ""

# Colors for output
GREEN='\033[0;32m'
BLUE='\033[0;34m'
YELLOW='\033[1;33m'
RED='\033[0;31m'
NC='\033[0m' # No Color

PARENT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"

# Step 1: Build the frontend with M1 World flavor
echo -e "${BLUE}🌐 Building frontend with M1 World flavor...${NC}"
cd "$PARENT_DIR"
# SKIP_FRONTEND=1 reuses an existing ../dist that was already built with VITE_ELECTRON_APP_ID (the vite build is the slow step).
if [ "${SKIP_FRONTEND:-0}" = "1" ] && [ -f "$PARENT_DIR/dist/index.html" ]; then
    echo -e "${YELLOW}⏭  Reusing existing frontend build (SKIP_FRONTEND=1)${NC}"
    grep -rlq "$VITE_ELECTRON_APP_ID" "$PARENT_DIR/dist/assets" || { echo -e "${RED}❌ dist does not contain $VITE_ELECTRON_APP_ID${NC}"; exit 1; }
else
    VITE_ELECTRON_APP_ID="$VITE_ELECTRON_APP_ID" pnpm run build
fi
echo -e "${GREEN}✅ Frontend ready${NC}"
echo ""

# Step 2: Copy frontend build to electron/app
echo -e "${BLUE}📁 Copying frontend build to electron/app...${NC}"
rm -rf "$SCRIPT_DIR/app"
cp -r "$PARENT_DIR/dist" "$SCRIPT_DIR/app"
echo -e "${GREEN}✅ Frontend copied${NC}"
echo ""

cd "$SCRIPT_DIR"

# Step 3: Write flavor file so capacitor.config reads it at runtime
echo -e "${BLUE}📝 Writing electron-flavor.json...${NC}"
echo '{"flavor":"m1","otaAppId":"com.m1world.app"}' > "$SCRIPT_DIR/electron-flavor.json"
echo -e "${GREEN}✅ Flavor file written${NC}"
echo ""

# Step 4: Patch package.json for M1 World branding
echo -e "${BLUE}📝 Patching package.json for M1 World...${NC}"
cp "$SCRIPT_DIR/package.json" "$SCRIPT_DIR/package.json.bak"
node -e "
const fs = require('fs');
const pkg = JSON.parse(fs.readFileSync('$SCRIPT_DIR/package.json', 'utf8'));
pkg.name = 'M1_World';
pkg.description = 'M1 World';
pkg.author = { name: 'M1 World' };
fs.writeFileSync('$SCRIPT_DIR/package.json', JSON.stringify(pkg, null, 2) + '\n');
"
echo -e "${GREEN}✅ package.json patched${NC}"
echo ""

# Step 5: Clean previous electron builds
echo -e "${BLUE}🧹 Cleaning previous builds...${NC}"
rm -rf dist-m1
rm -rf build
echo -e "${GREEN}✅ Clean complete${NC}"
echo ""

# Step 6: Ensure dependencies
echo -e "${BLUE}📦 Checking dependencies...${NC}"
if [ ! -d "node_modules" ]; then
    echo -e "${YELLOW}⚠️  node_modules not found, installing...${NC}"
    npm install
fi
echo -e "${GREEN}✅ Dependencies ready${NC}"
echo ""

# Step 5: Compile TypeScript
echo -e "${BLUE}📝 Compiling TypeScript...${NC}"
npm run build
if [ $? -ne 0 ]; then
    echo -e "${RED}❌ TypeScript compilation failed${NC}"
    exit 1
fi
echo -e "${GREEN}✅ TypeScript compiled${NC}"
echo ""

# Step 6: Verify node_modules structure
echo -e "${BLUE}🔍 Verifying node_modules structure...${NC}"
if [ -d "node_modules/.pnpm" ]; then
    echo -e "${YELLOW}⚠️  Detected pnpm structure${NC}"
    PNPM_SIZE=$(du -sh node_modules/.pnpm 2>/dev/null | cut -f1)
    echo "   .pnpm directory size: $PNPM_SIZE"
fi
MODULE_COUNT=$(find node_modules -type d -name "node_modules" | wc -l)
echo "   Found $MODULE_COUNT module directories"
echo -e "${GREEN}✅ node_modules verified${NC}"
echo ""

# Step 7: Build with electron-builder using M1 World config
echo -e "${BLUE}🔨 Building Windows installers (x64 + x86)...${NC}"
echo "   Using config: electron-builder.m1.json"
echo "   This will create:"
echo "   • NSIS installers for x64 and x86"
echo "   • Portable executables for x64 and x86"
echo ""

npx electron-builder build --win -c ./electron-builder.m1.json

if [ $? -ne 0 ]; then
    echo -e "${RED}❌ Build failed${NC}"
    exit 1
fi

echo ""
echo -e "${GREEN}✅ Build complete!${NC}"
echo ""

# Step 8: Show build results
echo "━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━"
echo -e "${BLUE}📊 M1 World Build Results:${NC}"
echo "━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━"
echo ""

if [ -d "dist-m1" ]; then
    echo "Installers:"
    ls -lh dist-m1/*.exe 2>/dev/null | awk '{print "  📦 " $9 " (" $5 ")"}'
    echo ""

    echo "Unpacked directories:"
    for dir in dist-m1/win-*unpacked; do
        if [ -d "$dir" ]; then
            SIZE=$(du -sh "$dir" 2>/dev/null | cut -f1)
            ARCH=$(basename "$dir" | sed 's/win-//' | sed 's/-unpacked//')
            echo "  📁 $ARCH: $SIZE"

            if [ -d "$dir/resources/app/node_modules" ]; then
                NM_SIZE=$(du -sh "$dir/resources/app/node_modules" 2>/dev/null | cut -f1)
                echo "     └─ node_modules: $NM_SIZE ✅"
            else
                echo "     └─ ⚠️  WARNING: node_modules missing!"
            fi
        fi
    done
    echo ""

    echo "Total dist size:"
    DIST_SIZE=$(du -sh dist-m1 2>/dev/null | cut -f1)
    echo "  💾 $DIST_SIZE"
    echo ""
fi

echo "━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━"
echo -e "${GREEN}✅ M1 World build completed successfully!${NC}"
echo "━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━"
echo ""
# Restore original package.json
echo -e "${BLUE}🔄 Restoring original package.json...${NC}"
mv "$SCRIPT_DIR/package.json.bak" "$SCRIPT_DIR/package.json"
echo -e "${GREEN}✅ package.json restored${NC}"
echo ""

echo "Installation tips:"
echo "  • x64 version for 64-bit Windows (most common)"
echo "  • Portable versions don't require installation"
echo ""
