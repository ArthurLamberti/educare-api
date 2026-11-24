package br.com.educare.api.student

import jakarta.validation.constraints.Email
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Past
import jakarta.validation.constraints.Size
import java.time.Instant
import java.time.LocalDate

data class CreateStudentRequest(
    @field:NotBlank @field:Size(max = 150)
    val name: String,

    @field:NotBlank @field:Email @field:Size(max = 255)
    val email: String,

    @field:Past
    val birthDate: LocalDate? = null,

    @field:NotBlank @field:Size(min = 8, max = 72)
    val initialPassword: String,

    /** Required for admins; ignored for teachers (the student is theirs). */
    val teacherId: Long? = null,
)

data class UpdateStudentRequest(
    @field:NotBlank @field:Size(max = 150)
    val name: String,

    @field:NotBlank @field:Email @field:Size(max = 255)
    val email: String,

    @field:Past
    val birthDate: LocalDate? = null,

    /** Admins only: reassign the student to another active teacher. Ignored for teachers. */
    val teacherId: Long? = null,
)

data class StudentResponse(
    val id: Long,
    val name: String,
    val email: String,
    val birthDate: LocalDate?,
    val teacherId: Long,
    val teacherName: String,
    val active: Boolean,
    val createdAt: Instant,
    /** The student's own daily conversation limit, or null for the platform default. */
    val conversationsPerDay: Int?,
    /** The limit that applies: [conversationsPerDay] or the platform default. */
    val effectiveConversationsPerDay: Int,
)

/** `null` goes back to the platform default; 0 blocks conversations. */
data class ConversationLimitRequest(
    @field:Min(0) @field:Max(50)
    val conversationsPerDay: Int?,
)

fun Student.toResponse(defaultConversationsPerDay: Int) = StudentResponse(
    id = requireNotNull(id),
    name = user.name,
    email = user.email,
    birthDate = birthDate,
    teacherId = requireNotNull(teacher.id),
    teacherName = teacher.name,
    active = user.active,
    createdAt = user.createdAt,
    conversationsPerDay = conversationsPerDay,
    effectiveConversationsPerDay = conversationsPerDay ?: defaultConversationsPerDay,
)
