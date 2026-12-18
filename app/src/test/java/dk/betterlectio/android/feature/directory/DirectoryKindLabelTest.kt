package dk.betterlectio.android.feature.directory

import dk.betterlectio.android.R
import org.junit.Assert.assertEquals
import org.junit.Test

/** Katalog shows Danish names for kinds, never the enum ("student", "teacher"). */
class DirectoryKindLabelTest {
    @Test
    fun `people use the person strings, filters the catalogue plurals`() {
        assertEquals(R.string.directory_person_kind_student, DirectoryEntityKind.STUDENT.labelRes())
        assertEquals(R.string.directory_person_kind_teacher, DirectoryEntityKind.TEACHER.labelRes())
        assertEquals(R.string.catalog_students, DirectoryEntityKind.STUDENT.pluralLabelRes())
        assertEquals(R.string.catalog_teachers, DirectoryEntityKind.TEACHER.pluralLabelRes())
        assertEquals(R.string.catalog_rooms, DirectoryEntityKind.ROOM.pluralLabelRes())
    }

    @Test
    fun `every kind has its own singular label`() {
        val labels = DirectoryEntityKind.entries.map { it.labelRes() }
        assertEquals(labels.size, labels.toSet().size)
    }
}
