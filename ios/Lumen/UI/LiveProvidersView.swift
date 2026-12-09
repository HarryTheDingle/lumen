import SwiftUI

/**
 * Live TV's providers: the account's IPTV logins (Xtream, M3U, Stalker), added, switched off and removed here or on the
 * TV, and synced, so every device signed in gets the same ones. Adding one reads a pasted login message (the engine reads
 * it, as the Android phone does), or it's typed in.
 */
struct LiveProvidersView: View {
    @State private var live = LiveTV.shared
    @State private var adding = false
    @State private var removing: LiveTV.Provider?

    var body: some View {
        List {
            Section {
                ForEach(live.providers) { p in
                    HStack(spacing: 12) {
                        VStack(alignment: .leading, spacing: 3) {
                            Text(p.name).font(.body.weight(.semibold))
                            Text(p.detail).font(.footnote).foregroundStyle(Dx.muted).lineLimit(2)
                        }
                        Spacer()
                        Toggle("On", isOn: Binding(get: { p.enabled }, set: { on in Task { await live.setProvider(p.id, on: on) } }))
                            .labelsHidden()
                            .tint(.green)
                    }
                    .swipeActions {
                        Button("Remove", role: .destructive) { removing = p }
                    }
                    .contextMenu {
                        Button("Remove", systemImage: "trash", role: .destructive) { removing = p }
                    }
                }
                Button { adding = true } label: { Label("Add a Provider", systemImage: "plus.circle.fill") }
            } footer: {
                Text("Your account's providers: added here or on your TV, they're on every device you're signed in on. Swipe one to remove it.")
            }
        }
        .navigationTitle("Live TV Providers")
        .navigationBarTitleDisplayMode(.inline)
        .task { live.loadProviders() }
        .sheet(isPresented: $adding) { NavigationStack { AddProviderView() } }
        .alert("Remove \(removing?.name ?? "")?", isPresented: Binding(get: { removing != nil }, set: { if !$0 { removing = nil } }), presenting: removing) { p in
            Button("Remove", role: .destructive) { Task { await live.removeProvider(p.id) } }
            Button("Cancel", role: .cancel) {}
        } message: { _ in
            Text("Its channels go from Live TV on every device signed in to your account.")
        }
    }
}

/** Adding a provider: paste the message it sent and the form fills itself, or type it in */
struct AddProviderView: View {
    @Environment(\.dismiss) private var dismiss
    @State private var live = LiveTV.shared
    @State private var type = "xtream"
    @State private var paste = ""
    @State private var f: [String: String] = ["connections": "1"]
    @State private var busy = false
    @State private var problem: String?

    private var fields: [String: String] { f.merging(["type": type]) { _, new in new } }

    var body: some View {
        Form {
            Section {
                TextField("Paste the login message here", text: $paste, axis: .vertical)
                    .lineLimit(3...8)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .onChange(of: paste) { _, text in read(text) }
            } footer: {
                Text("Paste the message your IPTV provider sent and Lumen fills the rest in.")
            }
            Section {
                Picker("Kind", selection: $type) {
                    Text("Xtream").tag("xtream")
                    Text("M3U").tag("m3u")
                    Text("Stalker").tag("stalker")
                }
                .pickerStyle(.segmented)
                field("Name (optional)", "name")
                switch type {
                case "xtream":
                    field("Server", "server", keyboard: .URL)
                    field("Username", "username")
                    SecureField("Password", text: binding("password"))
                case "m3u":
                    field("Playlist link", "playlist", keyboard: .URL)
                    field("Guide (XMLTV) link, optional", "guide", keyboard: .URL)
                default:
                    field("Portal link", "portal", keyboard: .URL)
                    field("MAC address", "mac")
                }
                LabeledContent("Screens it allows at once") {
                    TextField("1", text: binding("connections")).keyboardType(.numberPad).multilineTextAlignment(.trailing).frame(maxWidth: 80)
                }
            }
            if let problem {
                Section { Text(problem).foregroundStyle(.red) }
            }
        }
        .navigationTitle("Add a Provider")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
            ToolbarItem(placement: .confirmationAction) {
                Button(busy ? "Adding…" : "Add") { add() }
                    .disabled(busy || !live.formReady(fields))
            }
        }
    }

    private func binding(_ key: String) -> Binding<String> {
        Binding(get: { f[key] ?? "" }, set: { f[key] = $0 })
    }

    private func field(_ label: String, _ key: String, keyboard: UIKeyboardType = .default) -> some View {
        TextField(label, text: binding(key))
            .keyboardType(keyboard)
            .textInputAutocapitalization(key == "name" ? .words : .never)
            .autocorrectionDisabled()
    }

    private func read(_ text: String) {
        let found = live.readPaste(text)
        if let t = found["type"] { type = t }
        for (k, v) in found where k != "type" { f[k] = v }
    }

    private func add() {
        busy = true
        problem = nil
        Task {
            let wrong = await live.addProvider(fields)
            busy = false
            if let wrong { problem = wrong } else { dismiss() }
        }
    }
}
