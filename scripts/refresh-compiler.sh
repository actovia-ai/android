#!/bin/bash
# Optional. CI and Android builds use the checked-in compiler.
set -euo pipefail
cd "$(dirname "$0")/.."
desktop=${1:-../actovia}
ui="$desktop/packages/interactive-ui/src"
assets=app/src/main/assets
temp=$(mktemp -d)
trap 'rm -rf "$temp"' EXIT
cat > "$temp/bundle.ts" <<END
import '$(cd "$ui" && pwd)/native.ts'
import { evaluateExpression } from '$(cd "$ui" && pwd)/expression.ts'
Object.assign(globalThis, { evaluateExpression })
END
bun build "$temp/bundle.ts" --format=iife --target=browser --minify --outfile "$temp/compiled.js"
{
  echo '/* Generated from Actovia interactive-ui by scripts/refresh-compiler.sh. Includes Zod.'
  cat "$desktop/node_modules/zod/LICENSE"
  echo ' */'
  cat "$temp/compiled.js"
} > "$assets/compiler.js"

# The same MIT-licensed catalog the desktop loads. Its header includes the license.
gzip -cn9 "$desktop/src/renderer/assets/icons/interactive-hugeicons.catalog" > "$assets/icons.catalog.gz"
