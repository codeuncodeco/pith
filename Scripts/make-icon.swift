// Draws the app icon and writes Resources/AppIcon.icns.
// Run with: swift Scripts/make-icon.swift
import AppKit

func color(_ hex: Int, _ alpha: Double = 1) -> NSColor {
    NSColor(srgbRed: Double(hex >> 16 & 255) / 255, green: Double(hex >> 8 & 255) / 255, blue: Double(hex & 255) / 255, alpha: alpha)
}

func draw(_ pixels: Int) -> Data {
    let rep = NSBitmapImageRep(bitmapDataPlanes: nil, pixelsWide: pixels, pixelsHigh: pixels, bitsPerSample: 8, samplesPerPixel: 4,
                               hasAlpha: true, isPlanar: false, colorSpaceName: .deviceRGB, bytesPerRow: 0, bitsPerPixel: 0)!
    NSGraphicsContext.current = NSGraphicsContext(bitmapImageRep: rep)
    let context = NSGraphicsContext.current!.cgContext
    context.scaleBy(x: Double(pixels) / 1024, y: Double(pixels) / 1024)

    // Standard macOS tile: 824 points on a 1024 canvas.
    let tile = NSBezierPath(roundedRect: NSRect(x: 100, y: 100, width: 824, height: 824), xRadius: 186, yRadius: 186)
    NSGraphicsContext.saveGraphicsState()
    let shadow = NSShadow()
    shadow.shadowColor = color(0x000000, 0.28)
    shadow.shadowBlurRadius = 24
    shadow.shadowOffset = NSSize(width: 0, height: -10 * Double(pixels) / 1024)
    shadow.set()
    color(0xF7F8FA).setFill()
    tile.fill()
    NSGraphicsContext.restoreGraphicsState()
    NSGradient(starting: color(0xFFFFFF), ending: color(0xE9ECF1))!.draw(in: tile, angle: -90)

    // Gutter, then lines of text with the caret resting on the third.
    NSGraphicsContext.saveGraphicsState()
    tile.addClip()
    color(0xDCE1E9).setFill()
    NSRect(x: 100, y: 100, width: 170, height: 824).fill()
    color(0x2F6FEB, 0.12).setFill()
    NSRect(x: 100, y: 432, width: 824, height: 136).fill()
    NSGraphicsContext.restoreGraphicsState()

    func bar(_ x: Double, _ y: Double, _ width: Double, _ fill: NSColor) {
        fill.setFill()
        NSBezierPath(roundedRect: NSRect(x: x, y: y - 24, width: width, height: 48), xRadius: 24, yRadius: 24).fill()
    }
    for (i, y) in [772.0, 636, 500, 364, 228].enumerated() {
        color(i == 2 ? 0x2F6FEB : 0x9AA5B5).setFill()
        NSBezierPath(ovalIn: NSRect(x: 167, y: y - 18, width: 36, height: 36)).fill()
    }
    let ink = color(0x3A4250)
    bar(330, 772, 400, ink)
    bar(330, 636, 190, ink); bar(556, 636, 250, color(0x9AA5B5))
    bar(330, 500, 260, ink)
    bar(330, 364, 450, color(0x9AA5B5))
    bar(330, 228, 300, ink)
    color(0x2F6FEB).setFill()
    NSBezierPath(roundedRect: NSRect(x: 634, y: 438, width: 26, height: 124), xRadius: 13, yRadius: 13).fill()

    NSGraphicsContext.current?.flushGraphics()
    return rep.representation(using: .png, properties: [:])!
}

let set = FileManager.default.temporaryDirectory.appendingPathComponent("AppIcon.iconset")
try? FileManager.default.createDirectory(at: set, withIntermediateDirectories: true)
for size in [16, 32, 128, 256, 512] {
    try draw(size).write(to: set.appendingPathComponent("icon_\(size)x\(size).png"))
    try draw(size * 2).write(to: set.appendingPathComponent("icon_\(size)x\(size)@2x.png"))
}
let task = Process()
task.executableURL = URL(fileURLWithPath: "/usr/bin/iconutil")
task.arguments = ["-c", "icns", set.path, "-o", "Resources/AppIcon.icns"]
try task.run()
task.waitUntilExit()
exit(task.terminationStatus)
