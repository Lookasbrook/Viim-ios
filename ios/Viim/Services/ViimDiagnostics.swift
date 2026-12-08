import Foundation
import OSLog

enum ViimDiagnostics {
    private static let logger = Logger(subsystem: "com.yamstack.viim", category: "trip-pipeline")
    private static let ioQueue = DispatchQueue(label: "com.yamstack.viim.diagnostics")
    private static let maxLogBytes = 256_000

    static func logBuildIdentity(bundle: Bundle = .main) {
        let version = bundle.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "unknown"
        let build = bundle.object(forInfoDictionaryKey: "CFBundleVersion") as? String ?? "unknown"
        let gitSHA = bundle.object(forInfoDictionaryKey: "VIIMGitSHA") as? String ?? "unknown"
        let buildDate = bundle.object(forInfoDictionaryKey: "VIIMBuildDate") as? String ?? "unknown"
        log("app.launch version=\(version) build=\(build) sha=\(gitSHA) builtAt=\(buildDate)")
    }

    private static let timestampFormatter = ISO8601DateFormatter()

    static func log(_ message: String) {
        logger.info("\(message, privacy: .public)")
        appendToDisk(message)
        #if DEBUG
        print("[Viim] \(message)")
        #endif
    }

    private static func appendToDisk(_ message: String) {
        let now = Date()

        ioQueue.async {
            // Formateur partagé, utilisé uniquement sur la file série (il n'est pas thread-safe pour l'écriture).
            let line = "\(timestampFormatter.string(from: now)) \(message)\n"
            guard let data = line.data(using: .utf8),
                  let url = diagnosticsLogURL() else {
                return
            }

            do {
                let fileManager = FileManager.default
                try fileManager.createDirectory(
                    at: url.deletingLastPathComponent(),
                    withIntermediateDirectories: true
                )
                if !fileManager.fileExists(atPath: url.path) {
                    _ = fileManager.createFile(atPath: url.path, contents: nil)
                }

                let handle = try FileHandle(forWritingTo: url)
                defer { try? handle.close() }
                // API qui lève des erreurs Swift : l'ancienne `write(_:)` lève une NSException
                // non rattrapable (plantage) quand le disque est plein.
                try handle.seekToEnd()
                try handle.write(contentsOf: data)
                trimIfNeeded(url: url)
            } catch {
                logger.error("diagnostics.disk.write.failed")
            }
        }
    }

    private static func diagnosticsLogURL() -> URL? {
        FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first?
            .appendingPathComponent("ViimDiagnostics.log")
    }

    private static func trimIfNeeded(url: URL) {
        do {
            let attributes = try FileManager.default.attributesOfItem(atPath: url.path)
            let size = attributes[.size] as? NSNumber
            guard size?.intValue ?? 0 > maxLogBytes else {
                return
            }

            let data = try Data(contentsOf: url)
            let trimmed = Data(data.suffix(maxLogBytes / 2))
            try trimmed.write(to: url, options: .atomic)
        } catch {
            logger.error("diagnostics.disk.trim.failed")
        }
    }
}
