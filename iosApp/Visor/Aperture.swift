// Aperture additions by @msiav, 2026-12-28. AGPL-3.0
import SwiftUI
import AppIntents

enum AperturePage: String, Identifiable {
    case note, server
    var id: String { rawValue }
}

@MainActor final class ApertureRouter: ObservableObject {
    static let shared = ApertureRouter()
    @Published var page: AperturePage?
}

struct OpenScratchpad: AppIntent {
    static var title: LocalizedStringResource = "Open Aperture Scratchpad"
    static var openAppWhenRun: Bool = true
    @MainActor func perform() async throws -> some IntentResult {
        ApertureRouter.shared.page = .note
        return .result()
    }
}

struct OpenModelCheck: AppIntent {
    static var title: LocalizedStringResource = "Open Aperture Server Check"
    static var openAppWhenRun: Bool = true
    @MainActor func perform() async throws -> some IntentResult {
        ApertureRouter.shared.page = .server
        return .result()
    }
}

struct ApertureShortcuts: AppShortcutsProvider {
    static var appShortcuts: [AppShortcut] {
        AppShortcut(intent: OpenScratchpad(), phrases: ["Open scratchpad in \(.applicationName)"],
                    shortTitle: "Scratchpad", systemImageName: "square.and.pencil")
        AppShortcut(intent: OpenModelCheck(), phrases: ["Open server check in \(.applicationName)"],
                    shortTitle: "Server Check", systemImageName: "network")
    }
}

private final class NoRedirect: NSObject, URLSessionTaskDelegate {
    func urlSession(_ session: URLSession, task: URLSessionTask,
                    willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest,
                    completionHandler: @escaping @Sendable (URLRequest?) -> Void) {
        completionHandler(nil)
    }
}

private final class PanelState: ObservableObject {
    @Published var note = ""
    @Published var host = ""
    @Published var status = ""
    @Published var busy = false
    @Published var confirmDelete = false
}

struct AperturePanel: View {
    let page: AperturePage
    @Environment(\.dismiss) private var dismiss
    @StateObject private var model = PanelState()
    private var file: URL { URL.applicationSupportDirectory.appending(path: "aperture-note.txt") }

    var body: some View {
        NavigationStack {
            Form {
                if page == .note {
                    Section("One note on this iPhone") {
                        TextEditor(text: $model.note).frame(minHeight: 160)
                        Button("Save") { save() }
                        Button("Delete saved note", role: .destructive) { model.confirmDelete = true }
                            .confirmationDialog("Remove the note and discard edits?", isPresented: $model.confirmDelete) {
                                Button("Delete", role: .destructive) {
                                    do {
                                        if FileManager.default.fileExists(atPath: file.path) {
                                            try FileManager.default.removeItem(at: file)
                                        }
                                        model.note = ""
                                        model.status = "Deleted"
                                    } catch { model.status = "Could not delete the note." }
                                }
                            }
                    }
                    Text("Separate from the assistant diary. Save before closing. This panel never sends your note to a model.")
                } else {
                    Section("Tailscale hostname") {
                        TextField("machine.tailnet.ts.net", text: $model.host)
                            .textInputAutocapitalization(.never).autocorrectionDisabled().disabled(model.busy)
                        Button(model.busy ? "Checking…" : "Check service") { Task { await check() } }.disabled(model.busy)
                    }
                    Text("Sends an HTTPS GET to /v1/models on your server without a prompt or API key. This only checks the HTTP response.")
                }
                if !model.status.isEmpty { Text(model.status) }
            }
            .navigationTitle(page == .note ? "Scratchpad" : "Server check")
            .toolbar { Button("Done") { dismiss() } }
            .onAppear {
                if page == .note && FileManager.default.fileExists(atPath: file.path) {
                    do { model.note = try String(contentsOf: file, encoding: .utf8) }
                    catch { model.status = "Could not read saved note." }
                }
            }
        }
    }

    private func save() {
        do {
            try FileManager.default.createDirectory(at: file.deletingLastPathComponent(), withIntermediateDirectories: true)
            var destination = file
            try Data(model.note.utf8).write(to: destination, options: [.atomic, .completeFileProtection])
            var values = URLResourceValues()
            values.isExcludedFromBackup = true
            try destination.setResourceValues(values)
            model.status = "Saved on this iPhone"
        } catch { model.status = "Could not confirm save and backup exclusion." }
    }

    private func check() async {
        let name = model.host.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard name.range(of: #"^[a-z0-9-]{1,63}[.][a-z0-9-]{1,63}[.]ts[.]net$"#, options: .regularExpression) != nil,
              let url = URL(string: "https://" + name + "/v1/models") else {
            model.status = "Enter only machine.tailnet.ts.net."
            return
        }
        model.busy = true
        defer { model.busy = false }
        let config = URLSessionConfiguration.ephemeral
        config.httpCookieStorage = nil
        config.urlCredentialStorage = nil
        config.timeoutIntervalForRequest = 8
        config.timeoutIntervalForResource = 12
        let session = URLSession(configuration: config, delegate: NoRedirect(), delegateQueue: nil)
        defer { session.invalidateAndCancel() }
        do {
            let (_, response) = try await session.bytes(from: url)
            let code = (response as? HTTPURLResponse)?.statusCode ?? 0
            model.status = name + " · HTTP " + String(code)
            if code == 401 || code == 403 { model.status += " · Access restricted" }
        } catch { model.status = "Check the VPN, server and HTTPS certificate." }
    }
}
