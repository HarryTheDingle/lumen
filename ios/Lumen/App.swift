import SwiftUI
import UIKit
import WebKit

@main
struct DxbiApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var delegate
    @State private var stremio: Stremio

    init() {
        // Posters and backdrops: kept so rows scroll and the app opens without fetching them again
        URLCache.shared = URLCache(memoryCapacity: 80 << 20, diskCapacity: 600 << 20)
        Casting.shared.setUp()
        // (a new version in SideStore: looked for in the background too, and told with a notification)
        Updates.registerBackgroundCheck()
        let stremio = Stremio()
        LiveTV.shared.attach(stremio)
        _stremio = State(initialValue: stremio)
    }

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(stremio)
                .preferredColorScheme(.dark)
                .tint(.white)
        }
    }
}

final class AppDelegate: NSObject, UIApplicationDelegate {
    /** A phone stays upright, apart from the player, which turns it sideways. An iPad turns freely
     (Split View and Stage Manager need every way up) */
    static let isPad = UIDevice.current.userInterfaceIdiom == .pad
    static var orientations: UIInterfaceOrientationMask = isPad ? .all : .portrait
    /** The loading screen is up: the phone stays sideways for the player that follows (a stream change too) */
    static var holdSideways = false

    /** A phone turned sideways (the loading screen, the player) or back upright */
    @MainActor
    static func turn(sideways: Bool) {
        guard !isPad else { return }
        orientations = sideways ? .landscape : .portrait
        let scene = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first
        var top = scene?.windows.first { $0.isKeyWindow }?.rootViewController
        while let next = top?.presentedViewController { top = next }
        top?.setNeedsUpdateOfSupportedInterfaceOrientations()
        scene?.requestGeometryUpdate(.iOS(interfaceOrientations: orientations)) { _ in }
    }

    func application(_ application: UIApplication, supportedInterfaceOrientationsFor window: UIWindow?) -> UIInterfaceOrientationMask {
        Self.orientations
    }

    /** Downloads finished while the app was away: iOS wakes it to hear about them */
    func application(_ application: UIApplication, handleEventsForBackgroundURLSession identifier: String, completionHandler: @escaping () -> Void) {
        MainActor.assumeIsolated { Downloads.shared.backgroundDone = completionHandler }
    }
}

enum AppTab: Hashable { case home, discover, tv, library, search }

/** Where a tab's stack can go */
enum Route: Hashable {
    case title(TitleRef)
    /** A row's See All: a Discover link and the row's name */
    case browse(link: String, name: String)
    case library
    /** A cast or crew member's page: TMDB's person id, their name and photo (shown while it loads) */
    case person(id: String, name: String, photo: String?)
    /** A genre's page (Discover's Genres) */
    case genre(String)
    /** A Genius Browse mood's page, by its name */
    case genius(String)
    /** A franchise's page (Discover's Franchises): the list's own id, or "tmdb:" and TMDB's collection id */
    case franchise(id: String, name: String)
    /** A director's or writer's page: as a person's, with what they directed and wrote ([id] can be empty: found by name) */
    case filmmaker(id: String, name: String, photo: String?)
    /** A studio's page, from Search: TMDB's company id and its name */
    case studio(id: Int, name: String)
}

struct RootView: View {
    @Environment(Stremio.self) private var stremio
    @State private var tab = AppTab.home
    @State private var update: Updates.Release?
    @Environment(\.scenePhase) private var scenePhase

    var body: some View {
        @Bindable var stremio = stremio
        ZStack {
            // Stremio's page, working underneath (it has to be in the window, a little visible, to keep
            // running), drawn off the edge of the screen: at 2% it still showed faintly ("Page not found")
            PageHost(webView: stremio.page.webView)
                .opacity(0.02)
                .offset(x: -4000)
                .allowsHitTesting(false)
                .accessibilityHidden(true)
                .ignoresSafeArea()
            if stremio.swapping {
                // another account is being read in: Stremio's page starts again
                VStack(spacing: 16) { Logo(size: 54); ProgressView().tint(.white) }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if stremio.account?.signedIn == true && stremio.page.me.needsStreams {
                StreamsSetupView()
            } else if stremio.account?.signedIn == true || stremio.guest {
                if !stremio.profileChosen && stremio.viewers.count > 1 {
                    ProfilePicker { stremio.profileChosen = true }
                        .transition(.opacity)
                } else {
                    tabs
                }
            } else {
                LumenWelcome()
            }
        }
        .screenBackground()
        .fullScreenCover(isPresented: $stremio.tuning) { TasteSetup() }
        // (opened from the Profile sheet or its picker, the cover can't present under them: tried again until it shows)
        .task(id: stremio.tuningPending) {
            guard stremio.tuningPending else { return }
            while stremio.tuningPending && !Task.isCancelled {
                if !stremio.tuningShown {
                    stremio.tuning = false
                    try? await Task.sleep(for: .milliseconds(200))
                    stremio.tuning = true
                }
                try? await Task.sleep(for: .seconds(1.5))
            }
        }
        .overlay {
            if let launch = stremio.launch {
                LoadingScreen(screen: launch).transition(.opacity)
            }
        }
        .animation(.easeInOut(duration: 0.3), value: stremio.launch != nil)
        .overlay(alignment: .top) {
            VStack(spacing: 8) {
                if let ready = stremio.torBoxDownloads.first(where: \.ready) {
                    TorBoxReadyBanner(download: ready, onOpen: {
                        stremio.dismissTorBoxDownload(ready.torrentId)
                        if !ready.id.isEmpty {
                            stremio.pendingTitle = TitleRef(
                                type: ready.type.isEmpty ? "movie" : ready.type,
                                id: ready.id,
                                name: ready.title
                            )
                        }
                    }, onDismiss: {
                        stremio.dismissTorBoxDownload(ready.torrentId)
                    })
                    .transition(.move(edge: .top).combined(with: .opacity))
                }
                if let message = stremio.message {
                    Text(message)
                        .font(.subheadline.weight(.medium))
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 18)
                        .padding(.vertical, 12)
                        .glassEffect(.regular, in: .capsule)
                        .padding(.horizontal, 24)
                        .transition(.move(edge: .top).combined(with: .opacity))
                        .onTapGesture { stremio.message = nil }
                }
            }
            .padding(.top, 8)
        }
        .animation(.spring(duration: 0.35), value: stremio.message)
        .animation(.spring(duration: 0.35), value: stremio.torBoxDownloads.first(where: \.ready)?.torrentId)
        // A new release: offered once when the app opens or comes back (every few hours at most)
        .onChange(of: scenePhase, initial: true) { _, phase in
            guard phase == .active else { return }
            #if DEBUG
            if let i = ProcessInfo.processInfo.arguments.firstIndex(of: "-testPlayer"), i + 1 < ProcessInfo.processInfo.arguments.count, stremio.playback == nil, !stremio.debugPlayed {
                // (once a launch: closing it, or coming back to the app, played it again for ever)
                stremio.debugPlayed = true
                let url = ProcessInfo.processInfo.arguments[i + 1]
                Task { try? await Task.sleep(for: .seconds(2)); stremio.debugPlayer(url) }
            }
            #endif
            Task { if let found = await Updates.check() { update = found } }
        }
        .onChange(of: scenePhase) { _, phase in
            // (going away: the next background look for an update is booked; the first time, notifications are asked for)
            guard phase == .background else { return }
            Updates.scheduleBackgroundCheck()
        }
        .task { Updates.askToNotify() }
        .alert("Lumen \(update?.version ?? "") is ready", isPresented: Binding(get: { update != nil }, set: { if !$0 { update = nil } }), presenting: update) { release in
            Button("Open SideStore") { Updates.open(release) }
            Button("Skip This Version") { Updates.skip(release) }
            Button("Not Now", role: .cancel) {}
        } message: { release in
            Text((release.notes.isEmpty ? "" : release.notes + "\n\n") + "You have \(Page.version). Tap Update on Lumen in SideStore: your sign-in, settings and downloads stay.")
        }
    }

    private var tabs: some View {
        TabView(selection: $tab) {
            Tab("Home", systemImage: "house.fill", value: AppTab.home) {
                Stack(active: tab == .home) { HomeView() }
            }
            Tab("Discover", systemImage: "square.grid.2x2.fill", value: AppTab.discover) {
                Stack(active: tab == .discover) { DiscoverView() }
            }
            Tab("TV", systemImage: "tv.fill", value: AppTab.tv) {
                Stack(active: tab == .tv) { TVView() }
            }
            Tab("Library", systemImage: "rectangle.stack.fill", value: AppTab.library) {
                Stack(active: tab == .library) { LibraryView() }
            }
            Tab(value: AppTab.search, role: .search) {
                Stack(active: tab == .search) { SearchView() }
            }
        }
        // A sidebar on iPad (it folds into a tab bar at the top), the tab bar on a phone
        .tabViewStyle(.sidebarAdaptable)
        .tabBarMinimizeBehavior(.onScrollDown)
        .onChange(of: stremio.pendingSearch) { _, q in if q != nil { tab = .search } }
    }
}

private struct TorBoxReadyBanner: View {
    var download: TorBoxDownload
    var onOpen: () -> Void
    var onDismiss: () -> Void

    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: "checkmark.circle.fill")
                .font(.title3)
                .foregroundStyle(.green)
            Text("\(download.title) is ready to watch")
                .font(.subheadline.weight(.semibold))
                .lineLimit(2)
                .frame(maxWidth: .infinity, alignment: .leading)
            Button("Open", action: onOpen)
                .font(.subheadline.weight(.bold))
                .padding(.horizontal, 12)
                .padding(.vertical, 6)
                .foregroundStyle(.black)
                .background(.white, in: .capsule)
                .buttonStyle(.plain)
            Button(action: onDismiss) {
                Image(systemName: "xmark")
                    .font(.caption.weight(.bold))
                    .foregroundStyle(.white.opacity(0.75))
                    .frame(width: 28, height: 28)
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Dismiss")
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
        .glassEffect(.regular, in: .rect(cornerRadius: 20))
        .padding(.horizontal, 16)
    }
}

private struct ZoomKey: EnvironmentKey {
    static let defaultValue: Namespace.ID? = nil
}

extension EnvironmentValues {
    /** The tab's namespace: titles open by growing out of the card that was tapped */
    var zoom: Namespace.ID? {
        get { self[ZoomKey.self] }
        set { self[ZoomKey.self] = newValue }
    }
}

/** A tab's navigation, with every screen it can open */
struct Stack<Content: View>: View {
    var active: Bool = false
    @ViewBuilder var content: Content
    @Environment(Stremio.self) private var stremio
    @State private var path = NavigationPath()
    @Namespace private var zoom

    var body: some View {
        NavigationStack(path: $path) {
            content
                .navigationDestination(for: Route.self) { route in
                    Group {
                        switch route {
                        case .title(let ref):
                            // (slides in, as other pages: the zoom let a pull down close it by mistake. Back, or a swipe from the left edge)
                            TitleView(ref: ref)
                        case .browse(let link, let name):
                            BrowseView(link: link, name: name)
                        case .library:
                            LibraryView()
                        case .person(let id, let name, let photo):
                            PersonView(id: id, name: name, photo: photo)
                        case .genre(let name):
                            GenreView(name: name)
                        case .genius(let name):
                            GeniusBrowseView(moodName: name)
                        case .franchise(let id, let name):
                            FranchiseView(id: id, name: name)
                        case .filmmaker(let id, let name, let photo):
                            PersonView(id: id, name: name, photo: photo, crew: true)
                        case .studio(let id, let name):
                            StudioView(id: id, name: name)
                        }
                    }
                }
        }
        .environment(\.zoom, zoom)
        .onChange(of: stremio.pendingTitle) { _, ref in
            guard active, let ref else { return }
            stremio.pendingTitle = nil
            path.append(Route.title(ref))
        }
    }
}

extension View {
    /** The card a title opens from (see Stack) */
    @ViewBuilder
    func zoomSource(_ id: String) -> some View {
        modifier(ZoomSource(id: id))
    }
}

private struct ZoomSource: ViewModifier {
    var id: String
    @Environment(\.zoom) private var zoom
    func body(content: Content) -> some View {
        if let zoom { content.matchedTransitionSource(id: id, in: zoom) } else { content }
    }
}

/** The page, in the window but out of sight */
struct PageHost: UIViewRepresentable {
    let webView: WKWebView
    func makeUIView(context: Context) -> PageBox {
        let box = PageBox()
        PageBox.home = box
        box.take(webView)
        return box
    }
    func updateUIView(_ view: PageBox, context: Context) {}
}

/**
 * Where the page is. A web view out of the window stops working (iOS pauses its page), and the
 * player's full-screen cover takes the app's screens, this one included, out of the window while it
 * shows: so the page goes along with the player, under the video, and comes back when it closes.
 * Without that, watch progress and how the player closed only reached Stremio now and then.
 */
final class PageBox: UIView {
    static weak var home: PageBox?

    func take(_ webView: WKWebView) {
        webView.alpha = 1
        webView.isUserInteractionEnabled = true
        webView.frame = bounds
        webView.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        addSubview(webView)
    }

    /**
     * With the player, off the edge of its screen (kept the size it was, so the page isn't laid out
     * again). It has to stay in the window and a little visible, or iOS pauses the page; under the
     * picture, SwiftUI didn't keep it there, and Stremio's own player ("Page not found", its play
     * circle) showed faintly over the video. Its page also draws nothing while it's away.
     */
    static func lend(_ webView: WKWebView, to view: UIView) {
        let size = webView.bounds.size.width > 0 ? webView.bounds.size : CGSize(width: 400, height: 800)
        webView.autoresizingMask = []
        webView.frame = CGRect(origin: CGPoint(x: -size.width - 200, y: 0), size: size)
        webView.alpha = 0.02
        webView.isUserInteractionEnabled = false
        view.insertSubview(webView, at: 0)
        // (opacity: unlike visibility, nothing in the page can turn it back on)
        webView.evaluateJavaScript("document.documentElement.style.setProperty('opacity', '0', 'important')")
    }

    static func bringBack(_ webView: WKWebView) {
        webView.evaluateJavaScript("document.documentElement.style.removeProperty('opacity')")
        home?.take(webView)
    }
}
