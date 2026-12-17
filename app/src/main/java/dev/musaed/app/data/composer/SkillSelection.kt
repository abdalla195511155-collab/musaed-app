package dev.musaed.app.data.composer

import dev.musaed.app.data.AddOn
import dev.musaed.app.data.Conversation
import kotlinx.serialization.Serializable

/**
 * The skill the user picked for one conversation.
 *
 * It is kept on the conversation rather than in a global setting: a skill picked for this chat
 * must not follow him into the next one. The name and the component name are stored with the id
 * so the composer can show what is in play without reading the store first, and so a chip can
 * still say what it was when the files behind it are gone.
 */
@Serializable
data class SelectedSkill(
    val id: String,
    val name: String,
    val componentName: String = "",
    /**
     * True when the app chose this skill from the request rather than the user picking it.
     *
     * The distinction is what keeps the two from fighting: a skill the user picked is his and is
     * never replaced by one the model read, and a skill the app chose is replaced the moment he
     * picks another - or the moment the model reads a different one, which is the truth of what it
     * used.
     */
    val auto: Boolean = false
)

object SkillSelection {

    const val ADDON = "addon"
    const val PLUGIN = "plugin"
    const val LOCAL = "local"

    fun addOnSkillId(addOnId: String, skillName: String): String = "$ADDON:$addOnId:$skillName"

    fun pluginSkillId(recordId: String, entryPath: String): String = "$PLUGIN:$recordId:$entryPath"

    /** What the composer chip says: the skill, and the add-on it came from. */
    fun label(skill: SelectedSkill): String =
        if (skill.componentName.isBlank()) skill.name else "${skill.name} · ${skill.componentName}"

    /** The `/` token for a skill name: the same slug the composer inserts and the send path reads. */
    fun token(name: String): String =
        name.trim().lowercase().replace(Regex("\\s+"), "-").trim('-')

    /**
     * The token that names a skill inside its component: `/finance:reconciliation`.
     *
     * Claude namespaces every component under its plugin, so two plugins can both ship a skill
     * called `reconciliation` and both stay reachable. The bare name still works while it is
     * unambiguous; this is what settles it when it is not.
     */
    fun qualified(component: String, name: String): String = token("$component:$name")

    /** True when a token names this skill through its component. */
    fun matchesQualified(component: String, name: String, token: String): Boolean {
        if (component.isBlank()) return false
        return matches(qualified(component, name), token)
    }

    /** True when a token the user typed names this skill, by name or by slug. */
    fun matches(name: String, token: String): Boolean {
        val needle = token.trim().removePrefix("/").lowercase()
        return needle.isNotEmpty() &&
            (name.trim().lowercase() == needle || this.token(name) == needle)
    }
}

/** Reads and writes the skill a conversation carries, in one place so the rule is testable. */
object ConversationSkill {

    fun of(conversations: List<Conversation>, id: String): SelectedSkill? =
        conversations.firstOrNull { it.id == id }?.skill

    fun with(
        conversations: List<Conversation>,
        id: String,
        skill: SelectedSkill?
    ): List<Conversation> = conversations.map { if (it.id == id) it.copy(skill = skill) else it }
}

/**
 * How a picked skill reaches the model: the same loaded-skill section the "/" mention produces,
 * with one line saying it covers the whole conversation. No second mechanism, no new tool.
 */
object SkillInPlay {

    const val HEADER = "## Skill in play for this conversation"
    const val MAX_BODY_CHARS = 12_000

    fun block(skill: SelectedSkill, body: String): String {
        val origin = if (skill.componentName.isBlank()) "" else " from «${skill.componentName}»"
        return buildString {
            append(HEADER).append('\n')
            append("The user picked «").append(skill.name).append('»').append(origin)
            append(" for this conversation. Follow it on every message until they clear it in the composer.")
            append("\n\n## Skill: ").append(skill.name).append('\n')
            append(body.trim().take(MAX_BODY_CHARS))
        }
    }

    /** Said instead of a body when the files behind the choice are gone, so nothing is faked. */
    fun missing(skill: SelectedSkill): String =
        HEADER + "\n«" + skill.name + "» was picked for this conversation, but its files are not " +
            "on the device any more, so no instructions were loaded. Say so if the answer depends " +
            "on it, and ask the user to pick the skill again."

    /** True when the skill can still be read, so the composer can say so before a message is sent. */
    fun available(body: String?): Boolean = !body.isNullOrBlank()
}

/** Turns a stored choice back into the skill body, from whichever store actually holds it. */
/**
 * The words a user typed after a skill's name, put where the skill asks for them.
 *
 * Claude's skill files say `$ARGUMENTS` where the rest of the command goes. Musaed loaded the body
 * with the placeholder still in it, so a skill that reads `Reconcile $ARGUMENTS` asked the model to
 * reconcile the literal string. An empty argument list is substituted too, rather than leaving the
 * placeholder to be read as content.
 */
object SkillArguments {

    const val PLACEHOLDER = "\$ARGUMENTS"

    fun substitute(body: String, arguments: String): String {
        if (!body.contains(PLACEHOLDER)) return body
        val clean = arguments.trim()
        return body.replace(PLACEHOLDER, clean)
            .lines()
            .joinToString("\n")
            .replace(Regex("[ \t]+\n"), "\n")
            .trimEnd()
    }
}

object SkillResolution {

    fun body(
        skill: SelectedSkill,
        addOns: List<AddOn>,
        pluginBody: (String, String) -> String?
    ): String? = when {
        skill.id.startsWith(SkillSelection.PLUGIN + ":") -> {
            val rest = skill.id.removePrefix(SkillSelection.PLUGIN + ":")
            val recordId = rest.substringBefore(':')
            val entryPath = rest.substringAfter(':', "")
            if (recordId.isBlank() || entryPath.isBlank()) null else pluginBody(recordId, entryPath)
        }

        skill.id.startsWith(SkillSelection.ADDON + ":") -> {
            val rest = skill.id.removePrefix(SkillSelection.ADDON + ":")
            val addOnId = rest.substringBefore(':')
            val name = rest.substringAfter(':', "")
            val named = addOns.firstOrNull { it.id.equals(addOnId, ignoreCase = true) && it.enabled }
                ?.skills?.firstOrNull { it.name == name }
            // A disabled add-on's skill is not loaded: switching an add-on off has to mean off.
            named?.body
                ?: addOns.filter { it.enabled }.flatMap { it.skills }
                    .firstOrNull { it.name == name }?.body
        }

        else -> null
    }
}

/**
 * Who wins when the app and the user disagree about the skill in play.
 *
 * The app chooses from the request by default - the model reads a skill's SKILL.md and follows it,
 * the way Claude does - but a skill the user picked is his instruction and outranks it. So a pick
 * the user made is never replaced, and a pick the app made is replaced by the next one it makes or
 * by anything he chooses.
 */
object SkillPick {

    /** The skill in play after the model chose [chosen], or null when the user's pick stands. */
    fun fromModel(current: SelectedSkill?, chosen: SelectedSkill): SelectedSkill? =
        if (current != null && !current.auto) null else chosen.copy(auto = true)
}
