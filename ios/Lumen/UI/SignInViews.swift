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

/** The words of the account pages: the engine's, the same as the Android phones' */
private let guide = AccountGuide.shared

/** A row's name with what it's for under it */
struct ExplainedLabel: View {
    var words: Explained
    var icon: String?
    init(_ words: Explained, icon: String? = nil) { self.words = words; self.icon = icon }

    var body: some View {
        HStack(spacing: 14) {
            if let icon { Image(systemName: icon).font(.system(size: 18)).frame(width: 28) }
            VStack(alignment: .leading, spacing: 2) {
                Text(words.title)
                Text(words.note).font(.footnote).foregroundStyle(Dx.muted)
            }
        }
        .padding(.vertical, 2)
    }
}

/** Something these pages ask of the server: one at a time, and what came of it in words */
@MainActor @Observable private final class Asking {
    var busy = false
    var message: String?

    func run(_ done: String?, _ what: @escaping () async throws -> Void) {
        guard !busy else { return }
        busy = true
        Task {
            do { try await what(); if let done { message = done } } catch { message = error.words }
            busy = false
        }
    }
}

/**
 * Profile → Manage Accounts, only in the owner's login: who's asked to join, and everyone who has, by their email. Each
 * opens a page of what can be done; the AIOStreams template is a page of its own. The server refuses all of it to anyone else.
 */
struct ManageAccountsView: View {
    @Environment(Stremio.self) private var stremio
    @State private var accounts: [ManagedAccount]?
    @State private var problem: String?

    var body: some View {
        List {
            if let problem { Section { Text(problem) } }
            if let accounts {
                let asking = accounts.filter { $0.status == "waiting" }
                Section {
                    if asking.isEmpty { Text("No Requests").foregroundStyle(Dx.muted) }
                    ForEach(asking, id: \.account) { row($0) }
                } header: { Text("Waiting for You") } footer: { Text(guide.waiting) }
                Section {
                    ForEach(accounts.filter { $0.status != "waiting" }, id: \.account) { row($0) }
                } header: { Text("Accounts") } footer: { Text(guide.accounts) }
            } else if problem == nil { Section { ProgressView() } }
            Section {
                NavigationLink { StreamsTemplateView() } label: { ExplainedLabel(guide.everyone) }
            }
        }
        .navigationTitle("Manage Accounts")
        .refreshable { await load() }
        // (again on coming back from someone's page, where they may have been let in or blocked)
        .onAppear { Task { await load() } }
    }

    @ViewBuilder private func row(_ a: ManagedAccount) -> some View {
        if a.owner { person(a) } else { NavigationLink { ManagedAccountView(person: a) } label: { person(a) } }
    }

    private func person(_ a: ManagedAccount) -> some View {
        HStack {
            VStack(alignment: .leading, spacing: 2) {
                Text(a.title).foregroundStyle(.white).lineLimit(1).truncationMode(.middle)
                let note = a.note(now: Page.now)
                if !note.isEmpty { Text(note).font(.footnote).foregroundStyle(Dx.muted) }
            }
            Spacer()
            if a.owner { Text("You").foregroundStyle(Dx.muted) }
            else if a.status == "blocked" { Text("Blocked").foregroundStyle(.red) }
            else if a.shared { Text("Your Streams").font(.footnote).foregroundStyle(Dx.muted) }
        }
    }

    private func load() async {
        do { accounts = try await stremio.page.core.sync.accounts(); problem = nil } catch { problem = error.words }
    }
}

/** One person on Manage Accounts: what the owner can do about them, each with what it does */
private struct ManagedAccountView: View {
    @Environment(Stremio.self) private var stremio
    @Environment(\.dismiss) private var dismiss
    @State var person: ManagedAccount
    @State private var asking = Asking()
    @State private var blocking = false
    @State private var resetting = false

    private var sync: LumosEngine.Sync { stremio.page.core.sync }

    var body: some View {
        List {
            Section {
                VStack(alignment: .leading, spacing: 2) {
                    Text(person.title).font(.headline).textSelection(.enabled)
                    let note = person.note(now: Page.now)
                    if !note.isEmpty { Text(note).font(.footnote).foregroundStyle(Dx.muted) }
                }
            }
            if let message = asking.message { Section { Text(message).textSelection(.enabled) } }
            Section {
                switch person.status {
                case "waiting":
                    action(guide.approve) { set("ok", "\(person.title) is in.") }
                    action(guide.decline, danger: true) {
                        asking.run(nil) { try await sync.setAccount(account: person.account, status: "declined"); dismiss() }
                    }
                case "blocked":
                    action(guide.unblock) { set("ok", "\(person.title) can use Lumen again.") }
                default:
                    if person.shared { action(guide.unshare) { share(false) } } else { action(guide.share) { share(true) } }
                    if person.login { action(guide.reset) { resetting = true } }
                    action(guide.block, danger: true) { blocking = true }
                }
            } footer: { if person.status == "ok" && !person.login { Text(guide.noLogin) } }
        }
        .disabled(asking.busy)
        .navigationTitle("Account")
        .navigationBarTitleDisplayMode(.inline)
        .confirmationDialog("Block \(person.title)?", isPresented: $blocking, titleVisibility: .visible) {
            Button("Block", role: .destructive) { set("blocked", "\(person.title) is blocked.") }
        } message: { Text(guide.block.note) }
        .confirmationDialog("Reset the password for \(person.title)?", isPresented: $resetting, titleVisibility: .visible) {
            Button("Reset Password") {
                asking.run(nil) { asking.message = "New password for \(person.title): \(try await sync.resetPassword(account: person.account))" }
            }
        } message: { Text(guide.reset.note) }
    }

    private func action(_ words: Explained, danger: Bool = false, _ go: @escaping () -> Void) -> some View {
        Button(action: go) { ExplainedLabel(words) }.foregroundStyle(danger ? .red : .white)
    }

    private func set(_ status: String, _ done: String) {
        asking.run(done) { try await sync.setAccount(account: person.account, status: status); try await again() }
    }

    private func share(_ on: Bool) {
        asking.run(on ? "\(person.title) has your streams." : "\(person.title) no longer has your streams.") {
            try await sync.shareStreams(account: person.account, on: on)
            try await again()
        }
    }

    private func again() async throws {
        if let now = try await sync.accounts().first(where: { $0.account == person.account }) { person = now }
    }
}

/** Manage Accounts → Streams for Everyone: the owner's AIOStreams configuration that everyone's are copied from */
private struct StreamsTemplateView: View {
    @Environment(Stremio.self) private var stremio
    @State private var asking = Asking()
    @State private var isSet = false
    @State private var url = ""
    @State private var uuid = ""
    @State private var password = ""
    @State private var accessKey = ""

    private var sync: LumosEngine.Sync { stremio.page.core.sync }

    var body: some View {
        List {
            if let message = asking.message { Section { Text(message) } }
            Section {
                TextField("https:// Address", text: $url).keyboardType(.URL)
                TextField("Configuration UUID", text: $uuid)
                SecureField(isSet ? "Password (Saved)" : "Configuration Password", text: $password).textContentType(.oneTimeCode) // (or iOS offers a made-up password over it)
                SecureField("Access Key, If Yours Needs One", text: $accessKey).textContentType(.oneTimeCode)
                Button(asking.busy ? "Checking…" : "Check and Save") {
                    asking.run("AIOStreams is set up.") {
                        show(try await sync.setStreamsTemplate(url: url, uuid: uuid.trimmingCharacters(in: .whitespaces), password: password, accessKey: accessKey))
                        password = ""
                        accessKey = ""
                    }
                }
                .disabled(asking.busy || url.isEmpty || uuid.isEmpty)
            } header: { Text("AIOStreams") } footer: { Text(guide.templateHelp) }
            .textInputAutocapitalization(.never).autocorrectionDisabled()
        }
        .navigationTitle(guide.everyone.title)
        .navigationBarTitleDisplayMode(.inline)
        .task { if let got = try? await sync.streamsTemplate() { show(got) } }
    }

    private func show(_ t: StreamsTemplate) { isSet = t.set; url = t.url; uuid = t.uuid }
}

/** Profile → Account: a row for each part of it, saying what it's for, and Sign Out. The owner also has Addons and Stremio */
struct AccountSettingsView: View {
    @Environment(Stremio.self) private var stremio
    @State private var signingOut = false

    private var page: Page { stremio.page }

    var body: some View {
        List {
            Section {
                NavigationLink { StreamsKeyView() } label: { ExplainedLabel(guide.streams, icon: "play.rectangle.on.rectangle.fill") }
                if page.me.email != nil {
                    NavigationLink { LoginView() } label: { ExplainedLabel(guide.login, icon: "envelope.fill") }
                }
                NavigationLink { DevicesView() } label: { ExplainedLabel(guide.devices, icon: "tv.and.mediabox.fill") }
            } footer: { if let email = page.me.email, !email.isEmpty { Text("Signed in as \(email).") } }
            // (only in the owner's login)
            if page.me.owner {
                Section {
                    NavigationLink { AddonsView() } label: { ExplainedLabel(guide.addons, icon: "puzzlepiece.extension.fill") }
                    NavigationLink { FromStremioView() } label: { ExplainedLabel(guide.stremio, icon: "arrow.triangle.2.circlepath") }
                }
            }
            Section {
                Button(guide.signOut.title, role: .destructive) { signingOut = true }
                    .confirmationDialog("Sign out of Lumen on this device?", isPresented: $signingOut, titleVisibility: .visible) {
                        Button("Sign Out", role: .destructive) { stremio.signOut() }
                    }
            } footer: { Text(guide.signOut.note) }
        }
        .navigationTitle("Account")
    }
}

/** Account → Streams: the TorBox key */
private struct StreamsKeyView: View {
    @Environment(Stremio.self) private var stremio
    @State private var asking = Asking()
    @State private var torBox = ""

    var body: some View {
        List {
            Section {
                SecureField("TorBox API Key", text: $torBox).textContentType(.oneTimeCode).textInputAutocapitalization(.never).autocorrectionDisabled()
                Button(asking.busy ? "One Moment…" : "Set Up Streams") {
                    asking.run("Your streams are ready.") {
                        try await stremio.page.setUpStreams(torBox)
                        await stremio.loadHome()
                    }
                }
                .disabled(asking.busy || torBox.isEmpty)
            } footer: { Text(guide.streamsHelp) }
            if let message = asking.message { Section { Text(message).font(.footnote) } }
        }
        .navigationTitle(guide.streams.title)
        .navigationBarTitleDisplayMode(.inline)
        .onAppear { torBox = stremio.page.torBoxKey }
    }
}

/** Account → Email & Password: a password to change, or a first login for an account that came from Stremio */
private struct LoginView: View {
    @Environment(Stremio.self) private var stremio
    @State private var asking = Asking()
    @State private var newEmail = ""
    @State private var oldPassword = ""
    @State private var newPassword = ""

    private var page: Page { stremio.page }

    var body: some View {
        let login = page.me.email ?? ""
        List {
            Section {
                if login.isEmpty {
                    TextField("Email", text: $newEmail).textContentType(.username).keyboardType(.emailAddress).textInputAutocapitalization(.never).autocorrectionDisabled()
                } else {
                    SecureField("Current Password", text: $oldPassword).textContentType(.password)
                }
                SecureField("New Password", text: $newPassword).textContentType(.newPassword)
                Button(login.isEmpty ? "Save Login" : "Change Password") {
                    asking.run("Saved.") {
                        if login.isEmpty { try await page.core.sync.setLogin(email: newEmail.trimmingCharacters(in: .whitespaces), password: newPassword) }
                        else { try await page.core.sync.changePassword(old: oldPassword, new: newPassword) }
                        oldPassword = ""
                        newPassword = ""
                        await page.readMe()
                    }
                }
                .disabled(asking.busy || newPassword.isEmpty)
            } footer: {
                Text(login.isEmpty ? "Choose the email and password you'll sign in to Lumen with." : "You sign in as \(login).")
            }
            if let message = asking.message { Section { Text(message).font(.footnote) } }
        }
        .navigationTitle(guide.login.title)
        .navigationBarTitleDisplayMode(.inline)
    }
}

/** Account → Devices: let one in with its code, and the ones signed in */
private struct DevicesView: View {
    @Environment(Stremio.self) private var stremio
    @State private var asking = Asking()
    @State private var code = ""
    @State private var devices: [Device] = []

    private var page: Page { stremio.page }

    var body: some View {
        List {
            Section {
                TextField("Code on the Other Device", text: $code).textInputAutocapitalization(.characters).autocorrectionDisabled()
                Button("Approve") {
                    asking.run(nil) {
                        asking.message = "\(try await page.core.approveSignIn(code: code)) is signed in."
                        code = ""
                        await load()
                    }
                }
                .disabled(code.count < 8 || asking.busy)
            } header: { Text("Sign In a Device") } footer: { Text(guide.codeHelp) }
            if let message = asking.message { Section { Text(message).font(.footnote) } }
            if !devices.isEmpty {
                Section {
                    ForEach(devices, id: \.id) { d in
                        HStack {
                            Text(d.name)
                            Spacer()
                            if d.current { Text("This One").font(.footnote).foregroundStyle(Dx.muted) }
                            else {
                                Button("Sign Out", role: .destructive) { asking.run(nil) { try await page.core.sync.signOut(device: d); await load() } }.font(.footnote)
                            }
                        }
                    }
                } header: { Text("Signed In") } footer: { Text(guide.devicesHelp) }
            }
        }
        .navigationTitle(guide.devices.title)
        .navigationBarTitleDisplayMode(.inline)
        .task { await load() }
    }

    private func load() async { devices = (try? await page.core.sync.devices()) ?? devices }
}

/** Account → Stremio, only in the owner's login: history and addons brought across, and the two kept in step */
private struct FromStremioView: View {
    @Environment(Stremio.self) private var stremio
    @State private var asking = Asking()
    @State private var email = ""
    @State private var password = ""
    @State private var keepsStremio = false

    private var page: Page { stremio.page }

    var body: some View {
        List {
            if keepsStremio {
                Section {
                    Toggle(guide.keepStremio.title, isOn: Binding(get: { keepsStremio }, set: { if !$0 { page.keepStremio(nil); keepsStremio = false } }))
                } footer: { Text(guide.keepStremio.note) }
            }
            Section {
                TextField("Stremio Email", text: $email).textContentType(.username).keyboardType(.emailAddress).textInputAutocapitalization(.never).autocorrectionDisabled()
                SecureField("Stremio Password", text: $password).textContentType(.password)
                Button("Bring My History and Addons Across") { importStremio() }.disabled(email.isEmpty || password.isEmpty || asking.busy)
            } header: { Text("Bring from Stremio") } footer: { Text(guide.stremioHelp) }
            if let message = asking.message { Section { Text(message).font(.footnote) } }
        }
        .navigationTitle(guide.stremio.title)
        .navigationBarTitleDisplayMode(.inline)
        .onAppear { keepsStremio = page.core.keepsStremio }
    }

    private func importStremio() {
        asking.message = "Bringing your history across…"
        asking.run(nil) {
            let got = try await page.core.importStremio(email: email, password: password)
            password = ""
            page.keepStremio(got.stremioKey)
            keepsStremio = true
            let new = got.addons.filter { !page.addons.contains($0) && !$0.contains("v3-cinemeta") }
            if !new.isEmpty { page.addons += new }
            await page.syncNow()
            await stremio.loadHome()
            stremio.refreshExtras()
            asking.message = "Done: \(got.titles) titles and \(new.count) stream addon\(new.count == 1 ? "" : "s") from Stremio."
        }
    }
}

/** Errors from the engine, in words */
extension Error {
    var words: String {
        let ns = self as NSError
        return (ns.userInfo["KotlinException"] as? KotlinThrowable)?.message ?? ns.localizedDescription
    }
}
