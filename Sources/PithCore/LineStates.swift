import Foundation

/// The lexer state at the start of every line.
///
/// States are worked out in order and on demand. After an edit, lexing resumes
/// at the edited line and stops as soon as it agrees with what was there before,
/// so most keystrokes cost one line.
public final class LineStates {
    public let syntax: Syntax
    private var states: [LineState]
    /// `states[0..<valid]` are right.
    public private(set) var valid = 1
    /// Lines in `settleFrom..<settleTo` were right before the last edits. Once
    /// lexing reproduces one of them, all the rest are right too.
    private var settleFrom = 0
    private var settleTo = 0

    public init(syntax: Syntax, lineCount: Int) {
        self.syntax = syntax
        states = Array(repeating: 0, count: lineCount)
        if syntax == .plain { valid = lineCount }
    }

    public var isComplete: Bool { valid >= states.count }

    public func state(_ line: Int) -> LineState? { line < valid ? states[line] : nil }

    public func edit(_ change: LineIndex.Change) {
        let (first, removed, inserted) = (change.first, change.removed, change.inserted)
        states.replaceSubrange(first..<first + removed, with: repeatElement(0, count: inserted))
        guard syntax != .plain else { valid = states.count; return }
        guard first <= max(valid, settleTo) else { return }      // not reached yet

        func shift(_ line: Int) -> Int {
            line >= first + removed ? line + inserted - removed : min(line, first + inserted)
        }
        if settleTo > settleFrom {
            // Lines already re-lexed since the last edit no longer match the old tail.
            settleFrom = max(shift(max(settleFrom, valid)), first + inserted)
            settleTo = shift(settleTo)
        } else {
            settleFrom = first + inserted
            settleTo = shift(valid)
        }
        valid = min(valid, first)
    }

    /// Lexes ahead until `target` lines are valid or the time is up.
    /// Returns the lines whose state was recalculated.
    @discardableResult
    public func advance(to target: Int, text: NSString, index: LineIndex, deadline: DispatchTime? = nil) -> Range<Int> {
        let began = valid
        var changedTo = began
        let target = min(target, states.count)
        var buffer = [UInt16]()
        var sink = NullSink()

        while valid < target {
            // Take a batch of whole lines, about 32k units, or a single longer one.
            let firstLine = valid - 1
            let base = index.start(firstLine)
            var lastLine = firstLine + 1
            while lastLine < target, lastLine - firstLine < 4096, index.start(lastLine) - base < 32_768 { lastLine += 1 }
            let end = lastLine < index.count ? index.start(lastLine) : text.length
            if buffer.count < end - base { buffer = [UInt16](repeating: 0, count: end - base) }

            var settled = false
            buffer.withUnsafeMutableBufferPointer { pointer in
                text.getCharacters(pointer.baseAddress!, range: NSRange(location: base, length: end - base))
                let units = UnsafeBufferPointer(pointer)
                for line in firstLine + 1...lastLine where line < states.count {
                    let from = index.start(line - 1) - base, to = index.start(line) - base
                    let state = syntax.lex(UnsafeBufferPointer(rebasing: units[from..<to]), state: states[line - 1], into: &sink)
                    if line >= settleFrom, line < settleTo, states[line] == state {
                        valid = max(settleTo, line + 1)
                        settled = true
                        return
                    }
                    states[line] = state
                    valid = line + 1
                    changedTo = valid
                }
            }
            if settled || valid >= settleTo { settleFrom = 0; settleTo = 0 }
            if let deadline, DispatchTime.now() >= deadline { break }
        }
        return began..<changedTo
    }
}
