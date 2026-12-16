#!/bin/zsh
# Publishes dist/ to our public file store. Usage: ./upload.sh   (needs the AWS login of the media store)
set -e
cd "$(dirname "$0")"
to=s3://vacademy-media-storage-public/content-library/interactive/v1
packed=$(mktemp -d)
cp -R dist/. $packed/
# Sent already packed, because the CDN does not pack 3D models by itself.
find $packed -type f ! -name '*.jpg' -exec gzip -9 -n {} \; -exec mv {}.gz {} \;
put() { aws s3 cp $packed $to --recursive --only-show-errors --exclude '*' "$@"; }
put --include '*.html' --content-type 'text/html; charset=utf-8' --content-encoding gzip --cache-control 'public, max-age=300'
put --include '*.json' --content-type application/json --content-encoding gzip --cache-control 'public, max-age=86400'
put --include '*.glb' --content-type model/gltf-binary --content-encoding gzip --cache-control 'public, max-age=86400'
put --include '*.jpg' --content-type image/jpeg --cache-control 'public, max-age=86400'
rm -rf $packed
