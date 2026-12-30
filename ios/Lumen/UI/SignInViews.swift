import LumosEngine
import SwiftUI

/**
 * The first screen until they sign in: one Lumen login (email and password), or asking for an account, which waits here
 * until it's approved and then carries on by itself.
 */
struct LumenWelcome: View {
    @Environment(Stremio.self) private var stremio
    @State private var making = false
    @State private var name = ""
    @State private var email = ""
    @State private var password = ""
    @State private var busy = false
    @State private var problem: String?

    private var page: Page { stremio.page }
    private var filled: Bool { !email.isEmpty && !password.isEmpty && (!making || !name.isEmpty) }

    var body: some View {
        ScrollView {
            VStack(spacing: 18) {
                Logo(size: 64).padding(.top, 80)
                if page.me.waiting {
                    Text("Waiting to Be Approved").font(.title2.weight(.semibold))
                    Text("Your request has been sent. Lumen opens by itself once it's approved.")
                        .multilineTextAlignment(.center).foregroundStyle(Dx.muted)
                    ProgressView().tint(.white)
                    Button("Use Another Account") { page.stopWaiting(); making = false }.foregroundStyle(Dx.muted).padding(.top, 8)
                } else {
                    Text(making ? "Create your Lumen account." : "Sign in to Lumen.")
                        .multilineTextAlignment(.center).foregroundStyle(Dx.muted)
                    VStack(spacing: 12) {
                        if making {
                            TextField("Your Name", text: $name)
                                .textContentType(.name)
                                .padding(16).glassEffect(.regular, in: .rect(cornerRadius: 18))
                        }
                        TextField("Email", text: $email)
                            .textContentType(.username).keyboardType(.emailAddress)
                            .textInputAutocapitalization(.never).autocorrectionDisabled()
                            .padding(16).glassEffect(.regular, in: .rect(cornerRadius: 18))
                        SecureField("Password", text: $password)
                            .textContentType(making ? .newPassword : .password)
                            .padding(16).glassEffect(.regular, in: .rect(cornerRadius: 18))
                            .onSubmit { Task { await go() } }
                    }
                    .padding(.top, 20)
                    PrimaryPill(label: busy ? "One Moment…" : making ? "Create Account" : "Sign In", icon: "person.crop.circle") { Task { await go() } }
                        .disabled(busy || !filled)
                    Button(making ? "I Already Have an Account" : "Create an Account") { making.toggle(); problem = nil; page.me.problem = nil }
                        .foregroundStyle(.white).disabled(busy)
                    if let problem = problem ?? page.me.problem { Text(problem).font(.footnote).foregroundStyle(.red).multilineTextAlignment(.center) }
                }
            }
            .padding(.horizontal, 28)
            .frame(maxWidth: 460)
            .frame(maxWidth: .infinity)
        }
    }

    private func go() async {
        guard filled, !busy else { return }
        busy = true
        problem = nil
        page.me.problem = nil
        let mail = email.trimmingCharacters(in: .whitespaces), device = UIDevice.current.name
        do {
            let session = making
                ? try await page.core.sync.askForAccount(name: name, email: mail, password: password, deviceName: device)
                : try await page.core.sync.signIn(email: mail, password: password, deviceName: device)
            password = ""
            page.signedIn(session)
        } catch { problem = error.words }
        busy = false
    }
}

/** On the way in with no streams yet: the TorBox key, once. Lumen does the rest */
struct StreamsSetupView: View {
    @Environment(Stremio.self) private var stremio
    @State private var key = ""
    @State private var busy = false
    @State private var problem: String?

    var body: some View {
        ScrollView {
            VStack(spacing: 18) {
                Text("Set Up Your Streams").font(.title.bold()).padding(.top, 80)
                Text("Paste your TorBox API key. Lumen sets up your streams with it.")
                    .multilineTextAlignment(.center).foregroundStyle(Dx.muted)
                SecureField("TorBox API Key", text: $key)
                    .textContentType(.oneTimeCode)
                    .textInputAutocapitalization(.never).autocorrectionDisabled()
                    .padding(16).glassEffect(.regular, in: .rect(cornerRadius: 18))
                Link("Get My Key from torbox.app", destination: URL(string: "https://torbox.app/settings")!).foregroundStyle(.white)
                PrimaryPill(label: busy ? "Setting Up…" : "Set Up Streams", icon: "checkmark") {
                    busy = true
                    problem = nil
                    Task {
                        do { try await stremio.page.setUpStreams(key); await stremio.loadHome() } catch { problem = error.words }
                        busy = false
                    }
                }
                .disabled(busy || key.isEmpty)
                Button("Not Now") { stremio.page.skipStreams() }.foregroundStyle(Dx.muted).disabled(busy)
                if let problem { Text(problem).font(.footnote).foregroundStyle(.red).multilineTextAlignment(.center) }
            }
            .padding(.horizontal, 28)
            .frame(maxWidth: 460)
            .frame(maxWidth: .infinity)
        }
    }
}

/**
 * Profile → Manage Accounts, only in the owner's login: who's asked to join, everyone who has, and the AIOStreams
 * template their streams are copied from. The server refuses all of it to anyone else.
 */
struct ManageAccountsView: View {
    @Environment(Stremio.self) private var stremio
    @State private var accounts: [ManagedAccount]?
    @State private var picked: ManagedAccount?
    @State private var message: String?
    @State private var busy = false
    @State private var isSet = false
    @State private var url = ""
    @State private var uuid = ""
    @State private var password = ""
    @State private var accessKey = ""

    private var sync: LumosEngine.Sync { stremio.page.core.sync }

    var body: some View {
        List {
            if let message { Section { Text(message).textSelection(.enabled) } }
            if let accounts {
                let asking = accounts.filter { $0.status == "waiting" }
                Section {
                    if asking.isEmpty { Text("No Requests").foregroundStyle(Dx.muted) }
                    ForEach(asking, id: \.account) { a in
                        VStack(alignment: .leading, spacing: 10) {
                            names(a)
                            HStack(spacing: 12) {
                                Button("Approve") { act("\(a.title) is in.") { try await sync.setAccount(account: a.account, status: "ok") } }
                                    .buttonStyle(.borderedProminent).tint(.white).foregroundStyle(.black)
                                Button("Decline", role: .destructive) { act("Request declined.") { try await sync.setAccount(account: a.account, status: "declined") } }
                                    .buttonStyle(.bordered)
                            }
                            .disabled(busy)
                        }
                        .padding(.vertical, 4)
                    }
                } header: { Text("Waiting for You") } footer: { if asking.isEmpty { Text("New requests to join show here.") } }
                Section("Accounts") {
                    ForEach(accounts.filter { $0.status != "waiting" }, id: \.account) { a in
                        Button { picked = a } label: {
                            HStack {
                                names(a)
                                Spacer()
                                if a.owner { Text("You").foregroundStyle(Dx.muted) }
                                if a.status == "blocked" { Text("Blocked").foregroundStyle(.red) }
                                else if a.shared { Text("Your Streams").foregroundStyle(Dx.muted) }
                            }
                        }
                        .disabled(a.owner || busy)
                    }
                }
            } else { Section { ProgressView() } }
            Section {
                TextField("https:// Address", text: $url).keyboardType(.URL)
                TextField("Configuration UUID", text: $uuid)
                SecureField(isSet ? "Password (Saved)" : "Configuration Password", text: $password).textContentType(.oneTimeCode) // (or iOS offers a made-up password over it)
                SecureField("Access Key, If Yours Needs One", text: $accessKey).textContentType(.oneTimeCode)
                Button(busy ? "Checking…" : "Check and Save") {
                    act("AIOStreams is set up.") {
                        show(try await sync.setStreamsTemplate(url: url, uuid: uuid.trimmingCharacters(in: .whitespaces), password: password, accessKey: accessKey))
                        password = ""
                        accessKey = ""
                    }
                }
                .disabled(busy || url.isEmpty || uuid.isEmpty)
            } header: { Text("AIOStreams") } footer: {
                Text("Everyone's streams are a copy of this configuration with their own TorBox key. Save one on your AIOStreams with your addons, filters and sorting. Your own debrid keys are never copied, but anything typed into an addon's own options is.")
            }
            .textInputAutocapitalization(.never).autocorrectionDisabled()
        }
        .navigationTitle("Manage Accounts")
        .refreshable { await load() }
        .task {
            await load()
            if let got = try? await sync.streamsTemplate() { show(got) }
        }
        .confirmationDialog(picked?.title ?? "", isPresented: Binding(get: { picked != nil }, set: { if !$0 { picked = nil } }), titleVisibility: .visible, presenting: picked) { a in
            if a.status == "blocked" {
                Button("Unblock") { act("\(a.title) can use Lumen again.") { try await sync.setAccount(account: a.account, status: "ok") } }
            } else {
                if a.shared {
                    Button("Stop Sharing My Streams") { act("\(a.title) no longer has your streams.") { try await sync.shareStreams(account: a.account, on: false) } }
                } else {
                    Button("Share My Streams") { act("\(a.title) has your streams.") { try await sync.shareStreams(account: a.account, on: true) } }
                }
                Button("Block", role: .destructive) { act("\(a.title) is blocked.") { try await sync.setAccount(account: a.account, status: "blocked") } }
            }
            if a.email != nil {
                Button("Reset Password") { act(nil) { message = "New password for \(a.title): \(try await sync.resetPassword(account: a.account))" } }
            }
        } message: { a in Text(a.note) }
    }

    private func names(_ a: ManagedAccount) -> some View {
        VStack(alignment: .leading) {
            Text(a.title).foregroundStyle(.white)
            if !a.note.isEmpty { Text(a.note).font(.footnote).foregroundStyle(Dx.muted) }
        }
    }

    private func show(_ t: StreamsTemplate) { isSet = t.set; url = t.url; uuid = t.uuid }

    private func load() async {
        do { accounts = try await sync.accounts() } catch { message = error.words }
    }

    private func act(_ done: String?, _ what: @escaping () async throws -> Void) {
        busy = true
        Task {
            do { try await what(); if let done { message = done } } catch { message = error.words }
            await load()
            busy = false
        }
    }
}

/** Profile → Account: streams from a TorBox key, the Lumen login and signing in other devices. The owner also has the addon links and Stremio */
struct AccountSettingsView: View {
    @Environment(Stremio.self) private var stremio
    @State private var torBox = ""
    @State private var code = ""
    @State private var devices: [Device] = []
    @State private var email = ""
    @State private var password = ""
    @State private var busy = false
    @State private var message: String?
    @State private var keepsStremio = false
    @State private var signingOut = false
    @State private var newEmail = ""
    @State private var oldPassword = ""
    @State private var newPassword = ""

    private var page: Page { stremio.page }

    var body: some View {
        List {
            Section {
                SecureField("TorBox API key", text: $torBox).textContentType(.oneTimeCode).textInputAutocapitalization(.never).autocorrectionDisabled()
                Button(busy ? "One Moment…" : "Set Up Streams") {
                    run("Your streams are ready.") {
                        try await page.setUpStreams(torBox)
                        await stremio.loadHome()
                    }
                }
                .disabled(busy || torBox.isEmpty)
            } header: { Text("Streams") } footer: { Text("Your key is at torbox.app/settings. Paste it and Lumen sets up your streams with it, or changes the key they use.") }

            // (a password to change, or a first login for an account that came from Stremio)
            if let login = page.me.email {
                Section {
                    if login.isEmpty {
                        TextField("Email", text: $newEmail).textContentType(.username).keyboardType(.emailAddress).textInputAutocapitalization(.never).autocorrectionDisabled()
                    } else {
                        SecureField("Current Password", text: $oldPassword).textContentType(.password)
                    }
                    SecureField("New Password", text: $newPassword).textContentType(.newPassword)
                    Button(login.isEmpty ? "Save Login" : "Change Password") {
                        run("Saved.") {
                            if login.isEmpty { try await page.core.sync.setLogin(email: newEmail.trimmingCharacters(in: .whitespaces), password: newPassword) }
                            else { try await page.core.sync.changePassword(old: oldPassword, new: newPassword) }
                            oldPassword = ""
                            newPassword = ""
                            await page.readMe()
                        }
                    }
                    .disabled(busy || newPassword.isEmpty)
                } header: { Text("Lumen Login") } footer: {
                    Text(login.isEmpty ? "Choose the email and password you'll sign in to Lumen with." : "You sign in as \(login).")
                }
            }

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

            // (only in the owner's login)
            if page.me.owner { Section { NavigationLink("Addons") { AddonsView() } } footer: { Text("Add or remove addons by their link.") } }
            if page.me.owner { Section {
                TextField("Stremio email", text: $email).textContentType(.username).keyboardType(.emailAddress).textInputAutocapitalization(.never).autocorrectionDisabled()
                SecureField("Stremio password", text: $password).textContentType(.password)
                Button("Bring My History and Addons Across") { Task { await importStremio() } }.disabled(email.isEmpty || password.isEmpty || busy)
                if keepsStremio {
                    Toggle("Keep Stremio in Step", isOn: Binding(get: { keepsStremio }, set: { if !$0 { page.keepStremio(nil); keepsStremio = false } }))
                }
            } header: { Text("From Lumen and Stremio") } footer: {
                Text("Your stream addons, Lumen profiles, Continue Watching, watched titles and library come into Lumen. While you still use Lumen, what you watch here goes to Stremio and what you watch in Lumen comes back. Your password isn't kept.")
            } }

            if let message { Section { Text(message).font(.footnote) } }

            Section {
                Button("Sign Out", role: .destructive) { signingOut = true }
                    .confirmationDialog("Sign out of Lumen on this device?", isPresented: $signingOut, titleVisibility: .visible) {
                        Button("Sign Out", role: .destructive) { stremio.signOut() }
                    }
            }
        }
        .navigationTitle("Account")
        .onAppear {
            torBox = page.torBoxKey
            keepsStremio = page.core.keepsStremio
        }
        .task { await loadDevices() }
    }

    private func run(_ done: String, _ what: @escaping () async throws -> Void) {
        busy = true
        Task {
            do { try await what(); message = done } catch { message = error.words }
            busy = false
        }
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
            if !new.isEmpty { page.addons += new }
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
