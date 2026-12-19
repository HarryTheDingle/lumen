package lumos.engine

/** The film as it came out, beside its other versions (Versions, and the streams list's "Showing" line) */
const val AS_RELEASED = "As released"

/**
 * What each version of a film is (Describe's EDITIONS names them from the streams' names), for the info button in
 * Versions on every app. The streams don't say what's in a cut, so this is what the name means, said plainly.
 */
object Editions {
    fun about(edition: String?): String = when (edition) {
        null -> "The film as it was released in cinemas and on streaming."
        "Encore" -> "A re-release after the first run, usually with something added: a new scene, a tribute or an extra after the credits."
        "Director's Cut" -> "The director's own version: scenes cut for the cinema put back, and some re-edited. Often longer, sometimes a different ending."
        "Extended" -> "A longer cut with scenes that were left out of the cinema release added back. The story is the same."
        "Special Edition" -> "A later edition (Ultimate, Collector's, Anniversary) that usually adds scenes or restores the picture and sound."
        "Final Cut" -> "A definitive version made years later, re-edited and restored by the director."
        "Redux" -> "A re-edit made years later, with scenes added back that were cut from the original."
        "Unrated" -> "Not cut for an age rating: more violence, language or other scenes the rated release left out."
        "Brand New" -> "Another version released alongside the original, with changes to the film."
        "Re-release" -> "The film released again in cinemas, sometimes with small changes or a new scene."
        "Alternate Cut" -> "A different edit of the film, which may have another ending or a changed order of scenes."
        "Special Presentation" -> "A version made for a special showing, such as a fan event, often with extra footage."
        "Expanded" -> "A version with extra footage or bonus scenes that weren't in the release."
        "Black & White" -> "The same film with its colour taken out, made by the film-makers as a black and white version."
        else -> "Another version of the film, named $edition by its releases."
    }
}
