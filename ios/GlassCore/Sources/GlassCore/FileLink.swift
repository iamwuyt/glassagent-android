import Foundation
#if canImport(FoundationNetworking)
import FoundationNetworking
#endif
#if canImport(Security)
import Security
#endif

/// Chỉ chấp nhận đúng chứng chỉ có dấu nằm trong mã QR của PC.
class PinDelegate: NSObject, URLSessionDataDelegate, @unchecked Sendable {
    private let fingerprint: String?
    init(fingerprint: String?) { self.fingerprint = fingerprint }

    func urlSession(
        _ session: URLSession, didReceive challenge: URLAuthenticationChallenge,
        completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void
    ) {
        #if canImport(Security)
        if challenge.protectionSpace.authenticationMethod == NSURLAuthenticationMethodServerTrust, let fingerprint,
           let trust = challenge.protectionSpace.serverTrust {
            guard let leaf = (SecTrustCopyCertificateChain(trust) as? [SecCertificate])?.first,
                  Pairing.fingerprint(SecCertificateCopyData(leaf) as Data) == fingerprint else {
                return completionHandler(.cancelAuthenticationChallenge, nil)
            }
            return completionHandler(.useCredential, URLCredential(trust: trust))
        }
        #endif
        completionHandler(.performDefaultHandling, nil)
    }
}

/// Chuyển ảnh, video với PC qua HTTP trên cùng kết nối đã ghép nối (tài liệu giao thức, mục 4.10 và 7.7).
public final class FileLink: @unchecked Sendable {
    public typealias Progress = @Sendable (Int64) -> Void

    private let base: String
    private let headers: [String: String]
    private let wire: Wire
    private let session: URLSession

    public init(base: String, token: String, deviceId: String, fingerprint: String?) {
        self.base = base
        headers = ["X-Glass-Token": token, "X-Glass-Device": deviceId]
        wire = Wire(fingerprint: fingerprint)
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 60
        session = URLSession(configuration: config, delegate: wire, delegateQueue: nil)
    }

    deinit { session.invalidateAndCancel() }

    private func request(_ path: String, query: [String: String] = [:]) throws -> URLRequest {
        var c = URLComponents(string: base + path)
        if !query.isEmpty {
            c?.queryItems = query.sorted { $0.key < $1.key }.map { URLQueryItem(name: $0.key, value: $0.value) }
            // URLComponents giữ nguyên dấu "+", nhưng máy chủ đọc "+" thành khoảng trắng.
            let encoded = c?.percentEncodedQuery?.replacingOccurrences(of: "+", with: "%2B")
            c?.percentEncodedQuery = encoded
        }
        guard let url = c?.url else { throw ApiError(code: 0, detail: "Địa chỉ PC không hợp lệ") }
        var r = URLRequest(url: url)
        headers.forEach { r.setValue($1, forHTTPHeaderField: $0) }
        return r
    }

    private func check(_ code: Int, _ body: Data) throws {
        guard !(200..<300).contains(code) else { return }
        let message = Json.object(body)?.str("error") ?? ""
        let fallback = code == 404 ? "PC đang dùng bản cũ, hãy cập nhật GlassAgent trên PC." : "PC báo lỗi HTTP \(code)."
        throw ApiError(code: code, detail: message.isEmpty ? fallback : message)
    }

    /// `to`: các id máy nhận; rỗng = PC. Trả về tên tệp PC đã lưu.
    @discardableResult
    public func upload(_ file: URL, id: String, name: String, to: [String] = [], progress: @escaping Progress = { _ in }) async throws -> String {
        let size = (try FileManager.default.attributesOfItem(atPath: file.path)[.size] as? NSNumber)?.int64Value ?? 0
        var query = ["id": id, "name": name, "size": "\(size)"]
        if !to.isEmpty && to != ["pc"] { query["to"] = to.joined(separator: ",") }
        var r = try request("/files/upload", query: query)
        r.httpMethod = "POST"
        r.setValue("application/octet-stream", forHTTPHeaderField: "Content-Type")
        let (code, body) = try await wire.run(session.uploadTask(with: r, fromFile: file), sent: progress)
        try check(code, body)
        return Json.object(body)?.str("name", name) ?? name
    }

    /// Tải về `file`, tự tải tiếp từ chỗ đứt. Dừng khi 5 lần liên tiếp không nhận thêm byte nào.
    public func download(id: String, size: Int64, to file: URL, progress: @escaping Progress = { _ in }) async throws {
        if !FileManager.default.fileExists(atPath: file.path) { _ = FileManager.default.createFile(atPath: file.path, contents: nil) }
        let out = try FileHandle(forWritingTo: file)
        defer { try? out.close() }
        var done = Int64(try out.seekToEnd())
        var stuck = 0
        while done < size {
            try Task.checkCancellation()
            var r = try request("/files/download/\(id)")
            if done > 0 { r.setValue("bytes=\(done)-", forHTTPHeaderField: "Range") }
            let start = done
            do {
                let (code, body) = try await wire.run(session.dataTask(with: r), into: out, offset: start, received: progress)
                try check(code, body)
                // PC bỏ qua Range thì phải tải lại từ đầu.
                if start > 0 && code != 206 { throw ApiError(code: code, detail: "PC không cho tải tiếp.") }
            } catch let e as URLError where e.code != .cancelled {
                done = Int64(try out.seekToEnd())
                stuck = done > start ? 0 : stuck + 1
                if stuck >= 5 { throw e }
                try await Task.sleep(nanoseconds: 1_000_000_000)
                continue
            }
            done = Int64(try out.seekToEnd())
            if done == start { throw ApiError(code: 0, detail: "PC ngừng gửi giữa chừng.") }
        }
        if done != size { throw ApiError(code: 0, detail: "Tệp nhận được sai dung lượng.") }
    }

    /// Báo cho PC: waiting, done, error, canceled.
    public func status(_ id: String, _ state: String, message: String = "") async {
        guard var r = try? request("/files/status/\(id)") else { return }
        r.httpMethod = "POST"
        r.setValue("application/json", forHTTPHeaderField: "Content-Type")
        r.httpBody = Json.data(message.isEmpty ? ["state": state] : ["state": state, "message": message])
        _ = try? await wire.run(session.dataTask(with: r))
    }
}

/// Nhận sự kiện của từng tác vụ mạng, ghi thẳng dữ liệu xuống đĩa để video dài không chiếm bộ nhớ.
private final class Wire: PinDelegate, @unchecked Sendable {
    private struct Job {
        var body = Data()
        var out: FileHandle?
        var offset: Int64 = 0
        /// Mã HTTP đúng cho phần đang tải: 206 khi tải tiếp, 200 khi tải từ đầu.
        var wanted = 200
        var sent: FileLink.Progress?
        var received: FileLink.Progress?
        var error: Error?
        var done: CheckedContinuation<(Int, Data), Error>
    }

    private let lock = NSLock()
    private var jobs: [Int: Job] = [:]

    func run(
        _ task: URLSessionTask, into out: FileHandle? = nil, offset: Int64 = 0,
        sent: FileLink.Progress? = nil, received: FileLink.Progress? = nil
    ) async throws -> (Int, Data) {
        try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { c in
                lock.withLock { jobs[task.taskIdentifier] = Job(out: out, offset: offset, wanted: offset > 0 ? 206 : 200, sent: sent, received: received, done: c) }
                if Task.isCancelled { task.cancel() }
                task.resume()
            }
        } onCancel: { task.cancel() }
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
        lock.lock()
        guard var job = jobs[dataTask.taskIdentifier] else { return lock.unlock() }
        let code = (dataTask.response as? HTTPURLResponse)?.statusCode ?? 0
        // Chỉ ghi vào tệp khi máy chủ trả đúng phần đang cần; thông báo lỗi thì giữ riêng.
        if let out = job.out, code == job.wanted {
            do {
                try out.write(contentsOf: data)
                job.offset += Int64(data.count)
            } catch {
                job.error = ApiError(code: 0, detail: "iPhone không đủ chỗ trống.")
            }
        } else if job.body.count < 1_000_000 {
            job.body.append(data)
        }
        jobs[dataTask.taskIdentifier] = job
        lock.unlock()
        if job.error != nil { dataTask.cancel() } else if job.out != nil { job.received?(job.offset) }
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didSendBodyData n: Int64, totalBytesSent: Int64, totalBytesExpectedToSend: Int64) {
        lock.withLock { jobs[task.taskIdentifier]?.sent }?(totalBytesSent)
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        guard let job = lock.withLock({ jobs.removeValue(forKey: task.taskIdentifier) }) else { return }
        if let e = job.error ?? error { return job.done.resume(throwing: e) }
        job.done.resume(returning: ((task.response as? HTTPURLResponse)?.statusCode ?? 0, job.body))
    }
}
