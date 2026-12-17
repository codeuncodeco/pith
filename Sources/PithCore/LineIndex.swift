import Foundation

/// Start offset (UTF-16) of every line, kept up to date as the text changes.
///
/// An edit moves every later line, so rather than rewriting millions of offsets
/// per keystroke, one pending shift is remembered: entries from `stepIndex` on
/// are stored without `stepDelta` added. Edits close together only touch the
/// entries between them. Scintilla uses the same idea.
public final class LineIndex {
    private var starts: [Int] = [0]
    private var stepIndex = 0
    private var stepDelta = 0
    public private(set) var endings = LineEndingCounts()

    /// Lines `first..<first + removed` were replaced by `inserted` new ones.
    public struct Change: Equatable { public var first, removed, inserted: Int }

    public init(_ text: NSString = "") { rebuild(text) }

    public var count: Int { starts.count }

    public func start(_ line: Int) -> Int { starts[line] + (line >= stepIndex ? stepDelta : 0) }

    /// The line containing `offset`, counting from zero.
    public func line(at offset: Int) -> Int { max(0, firstLine { $0 > offset } - 1) }

    private func firstLine(where test: (Int) -> Bool) -> Int {
        var low = 0, high = starts.count
        while low < high {
            let mid = (low + high) / 2
            if test(start(mid)) { high = mid } else { low = mid + 1 }
        }
        return low
    }

    public func rebuild(_ text: NSString) {
        starts = [0]
        stepIndex = 0
        stepDelta = 0
        endings = LineEndingCounts()
        var previous: UInt16 = 0
        text.forEachChunk { base, units in
            for i in 0..<units.count {
                let unit = units[i]
                if unit == 10 {
                    if previous == 13 {           // second half of CRLF
                        endings.cr -= 1
                        endings.crlf += 1
                        starts[starts.count - 1] = base + i + 1
                    } else {
                        endings.lf += 1
                        starts.append(base + i + 1)
                    }
                } else if unit == 13 {
                    endings.cr += 1
                    starts.append(base + i + 1)
                }
                previous = unit
            }
        }
    }

    /// Updates the index after `old` (in previous coordinates) was replaced by
    /// `newLength` units. `text` is the text after the edit.
    @discardableResult
    public func edit(old: Range<Int>, newLength: Int, text: NSString) -> Change {
        // Whether a line starts at p depends only on the units either side of p.
        let from = max(1, old.lowerBound)
        let first = firstLine { $0 >= from }
        let end = max(first, firstLine { $0 > old.upperBound })

        var fresh = [Int]()
        let last = old.lowerBound + newLength
        if from <= last {
            let window = NSRange(location: from - 1, length: min(text.length, last + 1) - (from - 1))
            text.forEachChunk(in: window, overlap: 2) { base, units, isLast in
                // Each chunk decides positions base+1 ... base+count-1, the last one also its end.
                for i in 1..<(units.count + (isLast ? 1 : 0)) where base + i <= last {
                    let before = units[i - 1]
                    if before == 10 || (before == 13 && !(i < units.count && units[i] == 10)) {
                        fresh.append(base + i)
                    }
                }
            }
        }

        moveStep(to: end)
        starts.replaceSubrange(first..<end, with: fresh)
        stepIndex = first + fresh.count
        stepDelta += newLength - old.count
        return Change(first: first, removed: end - first, inserted: fresh.count)
    }

    private func moveStep(to target: Int) {
        if stepDelta != 0 {
            if target > stepIndex { for i in stepIndex..<target { starts[i] += stepDelta } }
            else { for i in target..<stepIndex { starts[i] -= stepDelta } }
        }
        stepIndex = target
    }
}

extension NSString {
    static let chunkSize = 1 << 16

    func forEachChunk(_ body: (_ base: Int, _ units: UnsafeBufferPointer<UInt16>) -> Void) {
        forEachChunk(in: NSRange(location: 0, length: length), overlap: 0) { base, units, _ in body(base, units) }
    }

    /// Copies `range` out piece by piece. Consecutive pieces share `overlap - 1` units.
    func forEachChunk(in range: NSRange, overlap: Int,
                      _ body: (_ base: Int, _ units: UnsafeBufferPointer<UInt16>, _ isLast: Bool) -> Void) {
        guard range.length > 0 else { return }
        var buffer = [UInt16](repeating: 0, count: min(range.length, Self.chunkSize))
        var position = range.location
        let end = NSMaxRange(range)
        while true {
            let n = min(buffer.count, end - position)
            let isLast = position + n == end
            buffer.withUnsafeMutableBufferPointer {
                getCharacters($0.baseAddress!, range: NSRange(location: position, length: n))
                body(position, UnsafeBufferPointer(rebasing: UnsafeBufferPointer($0)[0..<n]), isLast)
            }
            if isLast { return }
            position += n - max(0, overlap - 1)
        }
    }
}
