import Vision
import AppKit
// Prints every line of text in a picture with its box (0 to 1000, from the top left). usage: ocr picture ...
for path in CommandLine.arguments.dropFirst() {
  guard let im = NSImage(contentsOfFile: path), let cg = im.cgImage(forProposedRect: nil, context: nil, hints: nil) else { continue }
  let r = VNRecognizeTextRequest(); r.recognitionLevel = .accurate; r.usesLanguageCorrection = false; r.minimumTextHeight = 0.008
  try? VNImageRequestHandler(cgImage: cg).perform([r])
  print("## \((path as NSString).lastPathComponent) \(cg.width) \(cg.height)")
  for o in r.results ?? [] { let b = o.boundingBox; print("\(o.topCandidates(1)[0].string)\t\(Int(b.minX*1000))\t\(Int((1-b.maxY)*1000))\t\(Int(b.width*1000))\t\(Int(b.height*1000))") }
}
