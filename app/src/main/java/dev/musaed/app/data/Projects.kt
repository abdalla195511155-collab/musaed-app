package dev.musaed.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/** A project keeps standing instructions (and, later, files) that every chat inside it starts with. */
@Serializable
data class Project(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "مشروع جديد",
    val instructions: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

class ProjectStore(context: Context) {

    private val file = File(context.applicationContext.filesDir, "projects.json")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val _damaged = MutableStateFlow<DamageReport?>(null)

    /**
     * Set when the index on disk could not be read. The screen shows this instead of an empty
     * list, because "your data is damaged" and "you have no data" are not the same thing.
     */
    val damaged: StateFlow<DamageReport?> = _damaged.asStateFlow()

    /** The banner was read and closed. The kept copy of the damaged file is not touched. */
    fun dismissDamage() {
        _damaged.value = null
    }

    private val _projects = MutableStateFlow(read())
    val projects: StateFlow<List<Project>> = _projects.asStateFlow()

    private fun read(): List<Project> = when (val stored = JsonFile.load(file)) {
        is StoredText.Ok -> runCatching {
            json.decodeFromString(ListSerializer(Project.serializer()), stored.text)
        }.getOrElse { reportDamage(); emptyList() }
        is StoredText.Damaged -> {
            reportDamage()
            emptyList()
        }
        StoredText.Missing -> emptyList()
    }

    private fun reportDamage() {
        _damaged.value = DamagedData.report("المشاريع", file)
    }

    private fun write(list: List<Project>) {
        _projects.value = list.sortedByDescending { it.updatedAt }
        runCatching { JsonFile.writeAtomic(file, json.encodeToString(ListSerializer(Project.serializer()), list)) }
    }

    fun create(name: String, instructions: String = ""): Project {
        val project = Project(name = name.trim().ifBlank { "مشروع جديد" }, instructions = instructions)
        write(_projects.value + project)
        return project
    }

    fun update(project: Project) = write(
        _projects.value.map { if (it.id == project.id) project.copy(updatedAt = System.currentTimeMillis()) else it }
    )

    fun remove(id: String) = write(_projects.value.filterNot { it.id == id })

    fun find(id: String?): Project? = _projects.value.firstOrNull { it.id == id }
}
