import CryptoKit
import Foundation
import Network

/// The web pages inside the app, as Site.java does them on Android: a copy that ships with the app, newer copies taken
/// from the published site, and a server for this phone only. No page is written here.
final class Site {
    static let shared = Site()
    static let port: UInt16 = 47825      // always the same: the page's settings belong to the address
    static let origin = "http://127.0.0.1:\(port)/"
    private static let published = URL(string: "https://megathelegend.github.io/Open-UV5R-Mini/")!
    private static let listName = "files.json"

    private struct List: Decodable {
        let built: String
        let files: [String: String]
    }

    private let queue = DispatchQueue(label: "uv5r.site", attributes: .concurrent)
    private let bundled = Bundle.main.url(forResource: "site", withExtension: nil)!
    private let data: URL
    private var folder: URL              // the one being served, until the next start
    private var listener: NWListener?
    private var updating = false

    private init() {
        data = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("web", isDirectory: true)
        try? FileManager.default.createDirectory(at: data, withIntermediateDirectories: true)
        folder = bundled
        folder = newest()
    }

    private func newest() -> URL {
        guard let id = try? String(contentsOf: data.appendingPathComponent("current"), encoding: .utf8) else { return bundled }
        let got = data.appendingPathComponent(id.trimmingCharacters(in: .whitespacesAndNewlines), isDirectory: true)
        if let a = list(got), a.built > (list(bundled)?.built ?? "") { return got }
        return bundled
    }

    private func list(_ dir: URL) -> List? {
        guard let raw = try? Data(contentsOf: dir.appendingPathComponent(Self.listName)) else { return nil }
        return try? JSONDecoder().decode(List.self, from: raw)
    }

    private static func safe(_ name: String) -> Bool {
        if name.isEmpty || name.contains("\\") || name.contains(":") || name.contains("\0") { return false }
        return name.split(separator: "/", omittingEmptySubsequences: false).allSatisfy { !$0.isEmpty && $0 != "." && $0 != ".." }
    }

    // MARK: - The server

    /// Starts the server, or starts it again when iOS has taken its socket while the app was away. Main thread only.
    func ensureServing(then ready: (() -> Void)? = nil) {
        if let l = listener, l.state == .ready { ready?(); return }
        listener?.cancel()
        let parameters = NWParameters.tcp
        parameters.allowLocalEndpointReuse = true
        parameters.requiredLocalEndpoint = .hostPort(host: "127.0.0.1", port: NWEndpoint.Port(rawValue: Self.port)!)
        guard let l = try? NWListener(using: parameters) else { retry(ready); return }
        listener = l
        var waiting = ready
        l.newConnectionHandler = { [weak self] c in
            guard let self else { return }
            c.start(queue: self.queue)
            self.read(c, Data())
        }
        l.stateUpdateHandler = { [weak self, weak l] state in
            DispatchQueue.main.async {
                guard let self, let l, l === self.listener else { return }
                switch state {
                case .ready:
                    waiting?()
                    waiting = nil
                case .failed:
                    self.listener = nil
                    self.retry(waiting)
                    waiting = nil
                default:
                    break
                }
            }
        }
        l.start(queue: queue)
    }

    private func retry(_ ready: (() -> Void)?) {
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.5) { self.ensureServing(then: ready) }
    }

    private func read(_ c: NWConnection, _ sofar: Data) {
        c.receive(minimumIncompleteLength: 1, maximumLength: 16384) { [weak self] chunk, _, done, error in
            guard let self else { return }
            var request = sofar
            if let chunk { request.append(chunk) }
            if request.range(of: Data("\r\n\r\n".utf8)) != nil {
                self.answer(c, String(decoding: request, as: UTF8.self))
            } else if done || error != nil || request.count > 65536 {
                c.cancel()
            } else {
                self.read(c, request)
            }
        }
    }

    private func answer(_ c: NWConnection, _ request: String) {
        let lines = request.components(separatedBy: "\r\n")
        let word = lines[0].split(separator: " ").map(String.init)
        let host = lines.first { $0.lowercased().hasPrefix("host:") }?.dropFirst(5).trimmingCharacters(in: .whitespaces)
        // only our own address: another site's name pointed at 127.0.0.1 gets nothing
        guard host == "127.0.0.1:\(Self.port)" else { return send(c, "403 Forbidden") }
        guard word.count >= 2, word[0] == "GET" || word[0] == "HEAD" else { return send(c, "405 Method Not Allowed") }
        let path = word[1].prefix { $0 != "?" && $0 != "#" }
        var name = String(path.drop { $0 == "/" })
        name = name.removingPercentEncoding ?? ""
        if path == "/" || name.hasSuffix("/") { name += "index.html" }
        guard Self.safe(name), let body = try? Data(contentsOf: folder.appendingPathComponent(name)) else {
            return send(c, "404 Not Found")
        }
        send(c, "200 OK", type: Self.type(name), body: body, head: word[0] == "HEAD")
    }

    private func send(_ c: NWConnection, _ status: String, type: String? = nil, body: Data = Data(), head: Bool = false) {
        var h = "HTTP/1.1 \(status)\r\nContent-Length: \(body.count)\r\nCache-Control: no-cache\r\n"
        if let type { h += "Content-Type: \(type)\r\n" }
        h += "Connection: close\r\n\r\n"
        var out = Data(h.utf8)
        if !head { out.append(body) }
        c.send(content: out, contentContext: .finalMessage, isComplete: true,
               completion: .contentProcessed { _ in c.cancel() })
    }

    private static func type(_ name: String) -> String {
        switch (name as NSString).pathExtension {
        case "html": return "text/html; charset=utf-8"
        case "js", "mjs": return "text/javascript; charset=utf-8"
        case "css": return "text/css; charset=utf-8"
        case "json": return "application/json; charset=utf-8"
        case "wasm": return "application/wasm"
        case "png": return "image/png"
        case "jpg": return "image/jpeg"
        case "svg": return "image/svg+xml"
        case "webmanifest": return "application/manifest+json"
        case "txt", "md": return "text/plain; charset=utf-8"
        default: return "application/octet-stream"
        }
    }

    // MARK: - A newer copy of the published site, used from the next start

    /// Takes the published site if it is newer than the one in use. Main thread.
    func update() {
        if updating { return }
        updating = true
        let using = folder
        Task.detached(priority: .utility) {
            do {
                try await self.fetch(using: using)
            } catch {
                NSLog("uv5r: no site update: \(error)")
            }
            await MainActor.run { self.updating = false }
        }
    }

    struct FileFailed: LocalizedError {
        let name: String
        let why: String
        var errorDescription: String? { "\(name): \(why)" }
    }

    /// Three tries: one lost connection must not throw the whole download away.
    private func get(_ name: String, sha want: String) async throws -> Data {
        var why = ""
        for attempt in 1...3 {
            do {
                let body = try await get(name)
                if Self.sha(body) == want { return body }
                why = "is not what the list says"
            } catch {
                why = error.localizedDescription
            }
            try await Task.sleep(nanoseconds: UInt64(attempt) * 1_000_000_000)
        }
        throw FileFailed(name: name, why: why)
    }

    private func get(_ name: String) async throws -> Data {
        var request = URLRequest(url: Self.published.appendingPathComponent(name))
        request.cachePolicy = .reloadIgnoringLocalCacheData
        let (body, response) = try await URLSession.shared.data(for: request)
        let status = (response as? HTTPURLResponse)?.statusCode ?? 0
        guard status == 200 else { throw FileFailed(name: name, why: "HTTP \(status)") }
        return body
    }

    private static func sha(_ data: Data) -> String {
        SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
    }

    private func fetch(using: URL) async throws {
        let raw = try await get(Self.listName)
        let new = try JSONDecoder().decode(List.self, from: raw)
        if let have = list(using), new.built <= have.built { return }
        guard !new.files.isEmpty, new.files.keys.allSatisfy(Self.safe) else { throw URLError(.cannotParseResponse) }

        let fm = FileManager.default
        let id = "site-" + String(Self.sha(raw).prefix(12))
        let dir = data.appendingPathComponent(id, isDirectory: true)
        // what an interrupted download already got stays in the folder and is not fetched again; it is served only
        // once "current" names it, which is after the last file
        var left = Array(new.files)
        try await withThrowingTaskGroup(of: Void.self) { group in
            func start() {
                guard let (name, want) = left.popLast() else { return }
                group.addTask {
                    let file = dir.appendingPathComponent(name)
                    if (try? Data(contentsOf: file)).map(Self.sha) == want { return }
                    var body = try? Data(contentsOf: using.appendingPathComponent(name))
                    if body.map(Self.sha) != want { body = try await self.get(name, sha: want) }
                    try FileManager.default.createDirectory(at: file.deletingLastPathComponent(),
                                                            withIntermediateDirectories: true)
                    try body!.write(to: file, options: .atomic)
                }
            }
            for _ in 0..<6 { start() }
            while try await group.next() != nil {
                start()
            }
        }
        try raw.write(to: dir.appendingPathComponent(Self.listName))
        try Data(id.utf8).write(to: data.appendingPathComponent("current"), options: .atomic)
        for old in (try? fm.contentsOfDirectory(at: data, includingPropertiesForKeys: nil)) ?? [] {
            let n = old.lastPathComponent   // the one being served stays until the next start
            if n.hasPrefix("site-") && n != id && n != using.lastPathComponent { try? fm.removeItem(at: old) }
        }
    }
}
