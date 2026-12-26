import Foundation

/// Reads the elements it can and counts the ones it can't, so one bad entry doesn't cost the whole list.
struct Lossy<Element: Decodable>: Decodable {
    private(set) var elements: [Element] = []
    private(set) var skipped = 0

    private struct Anything: Decodable {
        init(from decoder: Decoder) throws {}
    }

    init(from decoder: Decoder) throws {
        var container = try decoder.unkeyedContainer()
        while !container.isAtEnd {
            if let element = try? container.decode(Element.self) {
                elements.append(element)
                continue
            }
            let before = container.currentIndex
            _ = try? container.decode(Anything.self)
            skipped += 1
            if container.currentIndex == before { break }
        }
    }
}

extension KeyedDecodingContainer {
    /// The value for a key, or the fallback when it is missing or has a form this version doesn't know.
    func value<T: Decodable>(_ key: Key, or fallback: @autoclosure () -> T) -> T {
        (try? decodeIfPresent(T.self, forKey: key)) ?? fallback()
    }

    func optional<T: Decodable>(_ key: Key, as type: T.Type = T.self) -> T? {
        try? decodeIfPresent(type, forKey: key)
    }
}
