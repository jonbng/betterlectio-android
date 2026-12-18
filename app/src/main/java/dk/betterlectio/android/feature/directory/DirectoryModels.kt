package dk.betterlectio.android.feature.directory

import androidx.annotation.StringRes
import dk.betterlectio.android.R

enum class DirectoryEntityKind {
    STUDENT, TEACHER, CLASS, HOLD, ROOM, GROUP, RESOURCE, OTHER
}

/** Danish/English name for one entity of this kind ("Elev", "Lærer", "Klasse" …). */
@StringRes
fun DirectoryEntityKind.labelRes(): Int = when (this) {
    DirectoryEntityKind.STUDENT -> R.string.directory_person_kind_student
    DirectoryEntityKind.TEACHER -> R.string.directory_person_kind_teacher
    DirectoryEntityKind.CLASS -> R.string.directory_kind_class
    DirectoryEntityKind.HOLD -> R.string.directory_kind_hold
    DirectoryEntityKind.ROOM -> R.string.directory_kind_room
    DirectoryEntityKind.GROUP -> R.string.directory_kind_group
    DirectoryEntityKind.RESOURCE -> R.string.directory_kind_resource
    DirectoryEntityKind.OTHER -> R.string.directory_kind_other
}

/** Plural name for filters and catalogue tiles ("Elever", "Lærere", "Klasser" …). */
@StringRes
fun DirectoryEntityKind.pluralLabelRes(): Int = when (this) {
    DirectoryEntityKind.STUDENT -> R.string.catalog_students
    DirectoryEntityKind.TEACHER -> R.string.catalog_teachers
    DirectoryEntityKind.CLASS -> R.string.catalog_classes
    DirectoryEntityKind.HOLD -> R.string.catalog_holds
    DirectoryEntityKind.ROOM -> R.string.catalog_rooms
    DirectoryEntityKind.GROUP -> R.string.catalog_groups
    DirectoryEntityKind.RESOURCE -> R.string.catalog_resources
    DirectoryEntityKind.OTHER -> R.string.directory_kind_other
}

data class DirectoryEntity(
    val id: String,
    val name: String,
    val kind: DirectoryEntityKind,
    val subtitle: String? = null,
    val avatarUrl: String? = null,
    val avatarUpdatedAt: Long? = null,
)
