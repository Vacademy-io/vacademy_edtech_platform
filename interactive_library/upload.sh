#!/bin/zsh
# Publishes dist/ to our public file store. Usage: ./upload.sh   (needs the AWS login of the media store)
set -e
cd "$(dirname "$0")"
to=s3://vacademy-media-storage-public/content-library/interactive/v1
packed=$(mktemp -d)
cp -R dist/. $packed/
# Sent already packed, because the CDN does not pack files this large by itself.
find $packed -type f \( -name '*.html' -o -name '*.js' -o -name '*.css' -o -name '*.svg' \) -exec gzip -9 -n {} \; -exec mv {}.gz {} \;
put() { aws s3 cp $packed $to --recursive --only-show-errors --exclude '*' "$@"; }
put --include '*.html' --content-type 'text/html; charset=utf-8' --content-encoding gzip --cache-control 'public, max-age=300'
put --include '*.js' --content-type 'text/javascript; charset=utf-8' --content-encoding gzip --cache-control 'public, max-age=86400'
put --include '*.css' --content-type 'text/css; charset=utf-8' --content-encoding gzip --cache-control 'public, max-age=86400'
put --include '*.svg' --content-type image/svg+xml --content-encoding gzip --cache-control 'public, max-age=86400'
for kind in png=image/png gif=image/gif jpeg=image/jpeg webp=image/webp mp3=audio/mpeg ogg=audio/ogg wav=audio/wav mp4=video/mp4 cur=image/x-icon; do
  put --include "*.${kind%%=*}" --content-type ${kind#*=} --cache-control 'public, max-age=86400'
done
put --include '*.jpg' --content-type image/jpeg --cache-control 'public, max-age=86400'
rm -rf $packed
