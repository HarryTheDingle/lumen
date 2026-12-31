package lumos.engine

/** A row or button and what it does, in a sentence */
data class Explained(val title: String, val note: String)

/**
 * The words of Profile's account pages (Account, Manage Accounts and the pages they open), the same on Android phones
 * and iOS: each row says what it's for before it's opened, and each button what it will do.
 */
object AccountGuide {
    // Profile
    val account = Explained("Account", "Your streams, login and devices")
    val manage = Explained("Manage Accounts", "Who else can use Lumen, and whose streams they get")

    // Account
    val streams = Explained("Streams", "The TorBox key Lumen finds and plays everything with.")
    val streamsHelp = "Your key is at torbox.app/settings. Paste it here to set up your streams, or to change the key they use."
    val login = Explained("Email & Password", "What you sign in to Lumen with.")
    val devices = Explained("Devices", "Sign in a TV with its code, and see or sign out what's signed in.")
    val addons = Explained("Addons", "Where streams come from. Add or remove them by their link.")
    val stremio = Explained("Stremio", "Bring your history and addons over from Stremio, and keep the two in step.")
    val stremioHelp = "Your stream addons, profiles, Continue Watching, watched titles and library come into Lumen. Your password isn't kept."
    val keepStremio = Explained("Keep Stremio in Step", "What you watch in Lumen goes to Stremio, and what you watch in Stremio comes here. Switching it off keeps your history in both.")
    val signOut = Explained("Sign Out", "Signs out this device only. Your profiles and history stay on your account.")

    // Devices
    val codeHelp = "Type the code the other device is showing. It signs in to your account."
    val devicesHelp = "Signing a device out doesn't delete anything. It can sign in again."

    // Manage Accounts
    val waiting = "People who have asked to join. They can't use Lumen until you approve them."
    val accounts = "Everyone who can sign in. Choose someone to share your streams, reset their password or block them."
    val everyone = Explained("Streams for Everyone", "The AIOStreams set-up each person's streams are copied from.")
    val templateHelp = "Everyone's streams are a copy of this configuration with their own TorBox key. Save one on your AIOStreams with your addons, filters and sorting. Your own debrid keys are never copied, but anything typed into an addon's own options is."

    // One person
    val approve = Explained("Approve", "They can use Lumen from now on, on any device they sign in to.")
    val decline = Explained("Decline", "Their request is deleted. They can ask again.")
    val share = Explained("Share My Streams", "They get your own streams, on your debrid accounts, so they don't need a TorBox key.")
    val unshare = Explained("Stop Sharing My Streams", "Your streams are taken off their account. They'll need a TorBox key of their own.")
    val reset = Explained("Reset Password", "Makes a new password for you to pass on. Their old one stops working.")
    val noLogin = "They still sign in with Stremio, so there's no Lumen password to reset."
    val block = Explained("Block", "They can't use Lumen on any device until you unblock them. Nothing is deleted.")
    val unblock = Explained("Unblock", "They can use Lumen again, with everything as it was.")
}
