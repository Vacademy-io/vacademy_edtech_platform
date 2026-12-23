#!/usr/bin/env ruby
# Give every brand its own asset catalog, so an app only ships its OWN splash.
#
#   ruby split_brand_assets.rb <ios/App dir>
#
# Why: every iOS target used to bundle the shared App/Assets.xcassets, and actool compiles every
# imageset in a catalog into the app's Assets.car. So one brand's app shipped the splash images of 14
# other brands, and App Review rejected it under Guideline 2.5.19 ("branding and configuration
# for multiple unrelated organizations"). (App icon sets are fine: actool only compiles the one
# named by ASSETCATALOG_COMPILER_APPICON_NAME.)
#
# What it does, idempotently:
#   1. moves App/Assets.xcassets/<Key>Splash.imageset (any Key; the generic "Splash" stays) to
#      App/BrandAssets/<Key>.xcassets/<Key>Splash.imageset;
#   2. adds App/BrandAssets/<Key>.xcassets to exactly the targets whose launch storyboard draws
#      <Key>Splash, and removes it from any other target.
# register-ios-app.sh runs it after adding a target; run it by hand after adding a splash.
require 'xcodeproj'
require 'fileutils'
require 'json'

ios = ARGV[0] or abort 'usage: split_brand_assets.rb <ios/App dir>'
shared = File.join(ios, 'App', 'Assets.xcassets')
brand_root = File.join(ios, 'App', 'BrandAssets')

# 1. move brand splash sets out of the shared catalog
Dir.glob(File.join(shared, '*Splash.imageset')).sort.each do |set|
  name = File.basename(set, '.imageset')
  next if name == 'Splash'
  key = name.delete_suffix('Splash')
  cat = File.join(brand_root, "#{key}.xcassets")
  FileUtils.mkdir_p(cat)
  File.write(File.join(cat, 'Contents.json'), JSON.pretty_generate({ info: { author: 'xcode', version: 1 } }) + "\n")
  dest = File.join(cat, File.basename(set))
  abort "#{dest} already exists — remove the duplicate in #{shared}" if File.exist?(dest)
  FileUtils.mv(set, dest)
  puts "moved #{name} -> BrandAssets/#{key}.xcassets"
end

catalogs = Dir.glob(File.join(brand_root, '*.xcassets')).sort.to_h do |cat|
  [File.basename(cat, '.xcassets'), Dir.glob(File.join(cat, '*.imageset')).map { |s| File.basename(s, '.imageset') }]
end

# 2. wire each catalog to the targets that use it
proj = Xcodeproj::Project.open(File.join(ios, 'App.xcodeproj'))
refs = {}
catalogs.each_key do |key|
  path = "App/BrandAssets/#{key}.xcassets"
  ref = proj.files.find { |f| f.path == path }
  unless ref
    group = proj.main_group['BrandAssets'] || proj.main_group.new_group('BrandAssets')
    ref = group.new_reference(path)
    ref.source_tree = 'SOURCE_ROOT'
    ref.name = "#{key}.xcassets"
  end
  refs[key] = ref
end

unused = catalogs.keys
proj.targets.each do |t|
  next unless t.respond_to?(:resources_build_phase) && t.product_type == 'com.apple.product-type.application'
  images = t.resources_build_phase.files.map(&:file_ref).compact.flat_map do |r|
    p = r.respond_to?(:real_path) ? r.real_path.to_s : ''
    # Base.lproj storyboards are variant groups; read their children
    paths = r.isa == 'PBXVariantGroup' ? r.children.map { |c| c.real_path.to_s } : [p]
    paths.select { |x| x.end_with?('.storyboard') && File.exist?(x) }.flat_map { |x| File.read(x).scan(/image name="([^"]+)"/).flatten }
  end.uniq
  want = catalogs.select { |_k, sets| (sets & images).any? }.keys
  have = t.resources_build_phase.files.select { |f| f.file_ref && refs.value?(f.file_ref) }
  have.each do |f|
    key = refs.key(f.file_ref)
    next if want.include?(key)
    t.resources_build_phase.remove_build_file(f)
    puts "#{t.name}: removed #{key}.xcassets"
  end
  want.each do |key|
    unused.delete(key)
    next if t.resources_build_phase.files.any? { |f| f.file_ref == refs[key] }
    t.resources_build_phase.add_file_reference(refs[key])
    puts "#{t.name}: added #{key}.xcassets"
  end
end
proj.save
unused.each { |k| warn "note: BrandAssets/#{k}.xcassets is used by no target's launch storyboard" }
puts "brand catalogs: #{catalogs.size}"
