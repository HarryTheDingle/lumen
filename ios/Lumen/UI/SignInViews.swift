import LumosEngine
import SwiftUI

/**
 * Signing in, as the TV does: with the Stremio account. This device joins that Stremio account's Lumen account (made for
 * it the first time, with its Lumen profiles and history), so profiles, Continue Watching and My List are the TV's, and
 * the account's stream addons come across in the same step. Two ways: the email and password (neither is kept), or
 * Stremio's link code for accounts that sign in with Google or Facebook.
 */
struct LumenWelcome: View {
    @Environment(Stremio.self) private var stremio
    @State private var email = ""
    @State private var password = ""
    @State private var link: (code: String, url: URL)?
    @State private var busy = false
    @State private var problem: String?

    var body: some View {
        ScrollView {
            VStack(spacing: 18) {
                Logo(size: 64).padding(.top, 80)
                if let link {
                    Text("Open link.stremio.com, sign in to Stremio, and enter")
                        .multilineTextAlignment(.center).foregroundStyle(Dx.muted)
                    Text(link.code).font(.system(size: 40, weight: .semibold, design: .monospaced)).tracking(4).padding(.vertical, 8)
                    Link("Open link.stremio.com", destination: link.url).foregroundStyle(.white)
                    ProgressView().tint(.white)
                    Button("Back") { self.link = nil }.foregroundStyle(Dx.muted).padding(.top, 8)
                } else {
                    Text("Sign in with your Stremio account.\nYour profiles, Continue Watching and My List come with you.")
                        .multilineTextAlignment(.center).foregroundStyle(Dx.muted)
                    VStack(spacing: 12) {
                        TextField("Email", text: $email)
                            .textContentType(.username).keyboardType(.emailAddress)
                            .textInputAutocapitalization(.never).autocorrectionDisabled()
                            .padding(16).glassEffect(.regular, in: .rect(cornerRadius: 18))
                        SecureField("Password", text: $password)
                            .textContentType(.password)
                            .padding(16).glassEffect(.regular, in: .rect(cornerRadius: 18))
                            .onSubmit { Task { await signIn() } }
                    }
                    .padding(.top, 20)
                    PrimaryPill(label: busy ? "Signing In…" : "Sign In", icon: "person.crop.circle") { Task { await signIn() } }
                        .disabled(busy || email.isEmpty || password.isEmpty)
                    Button("Sign In with a Stremio Link Code") { Task { await startLink() } }.foregroundStyle(.white).disabled(busy)
                }
                if let problem { Text(problem).font(.footnote).foregroundStyle(.red).multilineTextAlignment(.center) }
            }
            .padding(.horizontal, 28)
            .frame(maxWidth: 460)
            .frame(maxWidth: .infinity)
        }
        .task(id: link?.code) { await waitForLink() }
    }

    private func signIn() async {
        busy = true
        problem = nil
        do { await finish(try await stremio.page.core.stremioLogin(email: email.trimmingCharacters(in: .whitespaces), password: password)) }
        catch { problem = error.words }
        password = ""
        busy = false
    }

    /** With Stremio's key: the Lumen account joined, then the history and addons brought across (the TV's signInWithStremio) */
    private func finish(_ key: String) async {
        let page = stremio.page
        do {
            let session = try await page.core.signInWithStremio(key: key, deviceName: UIDevice.current.name)
            page.signedIn(session)
            if let got = try? await page.core.importStremio(key: key) {
                page.keepStremio(got.stremioKey)
                let new = got.addons.filter { !page.addons.contains($0) && !$0.contains("v3-cinemeta") }
                if !new.isEmpty { page.addons += new }
            } else {
                page.keepStremio(key)
            }
            await page.syncNow()
            await stremio.loadHome()
            stremio.refreshExtras()
        } catch { problem = error.words }
    }

    private func startLink() async {
        problem = nil
        guard let r = await StremioLink.get("https://link.stremio.com/api/v2/create?type=Create")?["result"] as? [String: Any],
              let code = r["code"] as? String, !code.isEmpty else { problem = "Couldn't reach Stremio. Try again."; return }
        link = (code, URL(string: r["link"] as? String ?? "https://link.stremio.com/\(code)") ?? URL(string: "https://link.stremio.com")!)
    }

    private func waitForLink() async {
        guard let link else { return }
        while !Task.isCancelled, self.link?.code == link.code {
            try? await Task.sleep(for: .seconds(3))
            let r = await StremioLink.get("https://link.stremio.com/api/v2/read?type=Read&code=\(link.code)")?["result"] as? [String: Any]
            let key = (r?["authKey"] as? String) ?? ((r?["data"] as? [String: Any])?["authKey"] as? String)
            if let key, !key.isEmpty {
                busy = true
                await finish(key)
                busy = false
                self.link = nil
                return
            }
        }
    }
}

/** Stremio's link codes (link.stremio.com), as the TV's Stremio.linkCreate / linkRead */
enum StremioLink {
    static func get(_ address: String) async -> [String: Any]? {
        guard let url = URL(string: address), let (data, _) = try? await URLSession.shared.data(from: url) else { return nil }
        return (try? JSONSerialization.jsonObject(with: data)) as? [String: Any]
    }
}

/** Profile → Account: TorBox, addons, signing in other devices, and bringing Stremio across again */
struct AccountSettingsView: View {
    @Environment(Stremio.self) private var stremio
    @State private var torBox = ""
    @State private var addonText = ""
    @State private var code = ""
    @State private var devices: [Device] = []
    @State private var email = ""
    @State private var password = ""
    @State private var busy = false
    @State private var message: String?
    @State private var keepsStremio = false

    private var page: Page { stremio.page }

    var body: some View {
        List {
            Section {
                SecureField("TorBox API key", text: $torBox).textInputAutocapitalization(.never).autocorrectionDisabled()
                    .onSubmit { page.torBoxKey = torBox }
            } header: { Text("TorBox") } footer: { Text("For playing torrents your addons find. Your key is at torbox.app/settings and stays on this device.") }

            Section {
                TextField("Addon links, one per line", text: $addonText, axis: .vertical).lineLimit(3...8)
                    .textInputAutocapitalization(.never).autocorrectionDisabled().font(.footnote.monospaced())
                Button("Save Addons") {
                    page.addons = addonText.split(whereSeparator: \.isNewline).map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
                    message = "Addons saved."
                    Task { await stremio.loadHome() }
                }
            } header: { Text("Stream Addons") } footer: { Text("StremThru Torz (set up with your TorBox key), Easynews+ and others, by their manifest link. Cinemeta is always on.") }

            Section("Sign In a Device") {
                TextField("Code shown on the other device", text: $code).textInputAutocapitalization(.characters).autocorrectionDisabled()
                Button("Approve") { Task { await approve() } }.disabled(code.count < 8 || busy)
                ForEach(devices, id: \.id) { d in
                    HStack {
                        Text(d.name + (d.current ? " (this one)" : ""))
                        Spacer()
                        if !d.current {
                            Button("Sign Out", role: .destructive) { Task { try? await page.core.sync.signOut(device: d); await loadDevices() } }.font(.footnote)
                        }
                    }
                }
            }

            Section {
                TextField("Stremio email", text: $email).textContentType(.username).keyboardType(.emailAddress).textInputAutocapitalization(.never).autocorrectionDisabled()
                SecureField("Stremio password", text: $password).textContentType(.password)
                Button("Bring My History and Addons Across") { Task { await importStremio() } }.disabled(email.isEmpty || password.isEmpty || busy)
                if keepsStremio {
                    Toggle("Keep Stremio in Step", isOn: Binding(get: { keepsStremio }, set: { if !$0 { page.keepStremio(nil); keepsStremio = false } }))
                }
            } header: { Text("From Lumen and Stremio") } footer: {
                Text("Your stream addons, Lumen profiles, Continue Watching, watched titles and library come into Lumen. While you still use Lumen, what you watch here goes to Stremio and what you watch in Lumen comes back. Your password isn't kept.")
            }

            if let message { Section { Text(message).font(.footnote) } }

            Section {
                Button("Sign Out", role: .destructive) {
                    Keychain.set("token", nil)
                    Keychain.set("account", nil)
                    exit(0)
                }
            }
        }
        .navigationTitle("Account")
        .onAppear {
            torBox = page.torBoxKey
            addonText = page.addons.joined(separator: "\n")
            keepsStremio = page.core.keepsStremio
        }
        .onDisappear { if torBox != page.torBoxKey { page.torBoxKey = torBox } }
        .task { await loadDevices() }
    }

    private func loadDevices() async { devices = (try? await page.core.sync.devices()) ?? [] }

    private func approve() async {
        busy = true
        do {
            message = "\(try await page.core.approveSignIn(code: code)) is signed in."
            code = ""
            await loadDevices()
        } catch { message = error.words }
        busy = false
    }

    private func importStremio() async {
        busy = true
        message = "Bringing your history across…"
        do {
            let got = try await page.core.importStremio(email: email, password: password)
            password = ""
            page.keepStremio(got.stremioKey)
            keepsStremio = true
            let new = got.addons.filter { !page.addons.contains($0) && !$0.contains("v3-cinemeta") }
            if !new.isEmpty { page.addons += new; addonText = page.addons.joined(separator: "\n") }
            await page.syncNow()
            await stremio.loadHome()
            stremio.refreshExtras()
            message = "Done: \(got.titles) titles and \(new.count) stream addon\(new.count == 1 ? "" : "s") from Stremio."
        } catch { message = error.words }
        busy = false
    }
}

/** Errors from the engine, in words */
extension Error {
    var words: String {
        let ns = self as NSError
        return (ns.userInfo["KotlinException"] as? KotlinThrowable)?.message ?? ns.localizedDescription
    }
}
