package com.ecoruta.app.features.profile.data.repository

// Implementación del repositorio de perfil y roles
// Consulta perfiles, ejecuta RPC switch_active_role y sube avatar a Storage

import com.ecoruta.app.features.profile.data.remote.dto.BusinessApplicationDto
import com.ecoruta.app.features.profile.data.remote.dto.CitizenDataDto
import com.ecoruta.app.features.profile.data.remote.dto.CompanySummaryDto
import com.ecoruta.app.features.profile.data.remote.dto.PendingRoleItemDto
import com.ecoruta.app.features.profile.data.remote.dto.ProfileDto
import com.ecoruta.app.features.profile.data.remote.dto.RecyclerApplicationDto
import com.ecoruta.app.features.profile.data.remote.dto.RecyclerDataDto
import com.ecoruta.app.features.profile.data.remote.dto.UserRoleItemDto
import com.ecoruta.app.features.profile.domain.model.ApprovedCompany
import com.ecoruta.app.features.profile.domain.model.Profile
import com.ecoruta.app.features.profile.domain.model.UserRole
import com.ecoruta.app.features.profile.domain.model.UserRolesSummary
import com.ecoruta.app.features.profile.domain.repository.ProfileRepository
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.query.Columns
import io.github.jan.supabase.postgrest.query.Order
import io.github.jan.supabase.storage.Storage
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import javax.inject.Inject

class ProfileRepositoryImpl @Inject constructor(
    private val auth: Auth,
    private val postgrest: Postgrest,
    private val storage: Storage,
) : ProfileRepository {

    // Consulta los datos del perfil activo combinando la información base y complementaria del usuario
    override suspend fun getProfile(): Result<Profile> = runCatching {
        // Obtiene el identificador del usuario autenticado en la sesión actual
        val user = auth.currentUserOrNull()
            ?: error("No existe una sesión activa para consultar el perfil")

        // Consulta los datos de identidad registrados en la tabla profiles
        val profileDto = postgrest.from("profiles")
            .select {
                filter { eq("id", user.id) }
            }
            .decodeSingleOrNull<ProfileDto>()
            ?: error("No se encontró el registro de perfil en la base de datos")

        // Consulta los datos de ciudadano como barrio y balance de puntos si existen
        val citizenDto = try {
            postgrest.from("citizens")
                .select {
                    filter { eq("profile_id", user.id) }
                }
                .decodeSingleOrNull<CitizenDataDto>()
        } catch (_: Exception) {
            null
        }

        // Consulta los datos del reciclador si cuenta con registro en la tabla recyclers
        val recyclerDto = try {
            postgrest.from("recyclers")
                .select(Columns.list("profile_id", "phone", "association_name", "company_id", "status", "id_document_pdf_url")) {
                    filter { eq("profile_id", user.id) }
                }
                .decodeSingleOrNull<RecyclerDataDto>()
        } catch (_: Exception) {
            null
        }

        // Consulta el nombre de la empresa vinculada cuando existe company_id
        val linkedCompanyName = recyclerDto?.companyId?.let { companyId ->
            try {
                postgrest.from("companies")
                    .select(Columns.list("id", "name", "type")) {
                        filter { eq("id", companyId) }
                    }
                    .decodeSingleOrNull<CompanySummaryDto>()
                    ?.name
            } catch (_: Exception) {
                null
            }
        }

        // Obtiene los roles aprobados y los que se encuentran pendientes de moderación
        val approvedRoles = getActiveRoles().getOrDefault(setOf(UserRole.CIUDADANO))
        val pendingRoles = getPendingRoles().getOrDefault(emptySet())

        // Determina el rol activo prefiriendo active_role y usando role_code como respaldo
        val rawActive = profileDto.activeRole ?: profileDto.roleCode ?: "citizen"
        val activeRole = UserRole.fromCode(rawActive)

        val resolvedPhone = if (activeRole == UserRole.RECICLADOR) {
            recyclerDto?.phone?.takeIf { it.isNotBlank() }
                ?: profileDto.phone?.takeIf { it.isNotBlank() }
                ?: citizenDto?.phone
        } else {
            citizenDto?.phone?.takeIf { it.isNotBlank() }
                ?: recyclerDto?.phone?.takeIf { it.isNotBlank() }
                ?: profileDto.phone
        }

        // Construye el modelo de dominio unificando la información de las tablas
        Profile(
            id = profileDto.id,
            fullName = profileDto.fullName ?: "Usuario",
            email = profileDto.email ?: user.email.orEmpty(),
            documentNumber = profileDto.documentId.orEmpty(),
            documentType = profileDto.documentType ?: "CC",
            activeRole = activeRole,
            approvedRoles = if (approvedRoles.isEmpty()) setOf(activeRole) else approvedRoles,
            pendingRoles = pendingRoles,
            // Asigna el barrio registrado o la ciudad sede por defecto para la visualización
            city = citizenDto?.neighborhood?.takeIf { it.isNotBlank() } ?: "Tuluá",
            ecoPoints = citizenDto?.ecopointsBalance ?: 0,
            photoUrl = profileDto.avatarUrl,
            phone = resolvedPhone,
            recyclerAssociation = recyclerDto?.associationName,
            recyclerCompanyId = recyclerDto?.companyId,
            recyclerCompanyName = linkedCompanyName,
            recyclerStatus = recyclerDto?.status,
            recyclerIdDocumentUrl = recyclerDto?.idDocumentPdfUrl,
        )
    }

    // Consulta todos los roles asignados y aprobados del usuario en la tabla user_roles
    override suspend fun getActiveRoles(): Result<Set<UserRole>> = runCatching {
        val userId = auth.currentUserOrNull()?.id
            ?: error("No existe una sesión activa para consultar roles")

        // Obtiene la lista de roles asignados desde user_roles
        val userRoles = postgrest.from("user_roles")
            .select {
                filter { eq("profile_id", userId) }
            }
            .decodeList<UserRoleItemDto>()

        val result = userRoles.map { UserRole.fromCode(it.roleCode) }.toMutableSet()

        // Si la tabla user_roles no tiene registros aún, toma el rol principal registrado en profiles
        if (result.isEmpty()) {
            val profile = postgrest.from("profiles")
                .select { filter { eq("id", userId) } }
                .decodeSingleOrNull<ProfileDto>()
            val baseRole = profile?.activeRole ?: profile?.roleCode
            if (!baseRole.isNullOrBlank()) {
                result.add(UserRole.fromCode(baseRole))
            } else {
                result.add(UserRole.CIUDADANO)
            }
        }
        // Todo usuario registrado en el sistema cuenta con el rol base de ciudadano
        result.add(UserRole.CIUDADANO)
        result
    }

    // Consulta si el usuario tiene postulaciones pendientes de aprobación en comercios o recicladores
    override suspend fun getPendingRoles(): Result<Set<UserRole>> = runCatching {
        val userId = auth.currentUserOrNull()?.id
            ?: error("No existe una sesión activa para consultar solicitudes pendientes")

        val pending = mutableSetOf<UserRole>()

        // Verifica si tiene una postulación de comercio aliado en estado pendiente
        val pendingBusinesses = try {
            postgrest.from("businesses")
                .select {
                    filter {
                        eq("profile_id", userId)
                        eq("status", "pendiente")
                    }
                }
                .decodeList<PendingRoleItemDto>()
        } catch (_: Exception) {
            emptyList()
        }

        // Verifica si tiene una postulación de reciclador en estado pendiente
        val pendingRecyclers = try {
            postgrest.from("recyclers")
                .select {
                    filter {
                        eq("profile_id", userId)
                        eq("status", "pendiente")
                    }
                }
                .decodeList<PendingRoleItemDto>()
        } catch (_: Exception) {
            emptyList()
        }

        if (pendingBusinesses.isNotEmpty()) pending.add(UserRole.COMERCIO)
        if (pendingRecyclers.isNotEmpty()) pending.add(UserRole.RECICLADOR)

        pending
    }

    // Obtiene un resumen completo con el rol activo, los aprobados y los pendientes
    override suspend fun getUserRolesSummary(): Result<UserRolesSummary> = runCatching {
        val userId = auth.currentUserOrNull()?.id
            ?: error("No existe una sesión activa")

        val profile = postgrest.from("profiles")
            .select { filter { eq("id", userId) } }
            .decodeSingleOrNull<ProfileDto>()

        val active = UserRole.fromCode(profile?.activeRole ?: profile?.roleCode ?: "citizen")
        val approved = getActiveRoles().getOrDefault(setOf(active))
        val pending = getPendingRoles().getOrDefault(emptySet())

        UserRolesSummary(
            activeRole = active,
            approvedRoles = approved,
            pendingRoles = pending,
        )
    }

    // Conmuta el rol activo en sesión ejecutando la función RPC en Supabase
    override suspend fun switchActiveRole(role: UserRole): Result<Unit> = runCatching {
        val userId = auth.currentUserOrNull()?.id
            ?: error("No existe una sesión activa para conmutar de rol")

        // Busca el código textual que coincide con el rol solicitado en los roles del usuario
        val userRoles = postgrest.from("user_roles")
            .select { filter { eq("profile_id", userId) } }
            .decodeList<UserRoleItemDto>()

        val matchingRoleCode = userRoles.firstOrNull { UserRole.fromCode(it.roleCode) == role }?.roleCode
            ?: role.roleCode

        try {
            // Invoca la función almacenada switch_active_role en la base de datos
            postgrest.rpc(
                function = "switch_active_role",
                parameters = buildJsonObject {
                    put("p_role_code", matchingRoleCode)
                },
            )
        } catch (_: Exception) {
            // Sincronización directa en tabla profiles si la función RPC no está disponible
            postgrest.from("profiles").update(
                mapOf(
                    "active_role" to matchingRoleCode,
                    "role_code" to matchingRoleCode,
                ),
            ) {
                filter { eq("id", userId) }
            }
        }
    }

    // Inserta la solicitud de postulación en la tabla recyclers con estado inicial pendiente
    override suspend fun submitRecyclerRoleRequest(
        phone: String,
        associationName: String?,
        companyId: String?,
        idDocumentPdfUrl: String?,
    ): Result<Unit> = runCatching {
        val userId = auth.currentUserOrNull()?.id
            ?: error("No existe una sesión activa para radicar la postulación")

        postgrest.from("recyclers").insert(
            RecyclerApplicationDto(
                profileId = userId,
                phone = phone,
                associationName = associationName,
                companyId = companyId,
                idDocumentPdfUrl = idDocumentPdfUrl,
                status = "pendiente",
            ),
        )
    }

    // Inserta los datos del establecimiento en la tabla businesses con estado inicial pendiente
    override suspend fun submitBusinessRoleRequest(
        businessName: String,
        category: String,
        address: String,
        rutPdfUrl: String?,
    ): Result<Unit> = runCatching {
        val userId = auth.currentUserOrNull()?.id
            ?: error("No existe una sesión activa para radicar la postulación")

        postgrest.from("businesses").insert(
            BusinessApplicationDto(
                profileId = userId,
                businessName = businessName,
                category = category,
                address = address,
                rutPdfUrl = rutPdfUrl,
                status = "pendiente",
            ),
        )
    }

    // Sube el archivo de imagen al bucket de avatares en Supabase Storage y actualiza la URL en el perfil
    override suspend fun updateAvatar(
        imageBytes: ByteArray,
        extension: String,
    ): Result<String> = runCatching {
        val userId = auth.currentUserOrNull()?.id
            ?: error("No existe una sesión activa para actualizar el avatar")

        // Genera una ruta única para la imagen del usuario utilizando su identificador y la marca de tiempo
        val fileName = "${userId}_${System.currentTimeMillis()}.$extension"
        val path = "$userId/$fileName"

        val bucket = storage.from("avatars")
        bucket.upload(path, imageBytes) {
            upsert = true
        }

        // Obtiene la dirección pública para almacenar la referencia en el perfil
        val publicUrl = bucket.publicUrl(path)

        postgrest.from("profiles").update(
            mapOf("avatar_url" to publicUrl),
        ) {
            filter { eq("id", userId) }
        }

        publicUrl
    }

    // Elimina la URL del avatar del usuario autenticado en la tabla profiles
    override suspend fun removeAvatar(): Result<Unit> = runCatching {
        val userId = auth.currentUserOrNull()?.id
            ?: error("No existe una sesión activa para eliminar el avatar")

        postgrest.from("profiles").update(
            buildJsonObject {
                put("avatar_url", JsonNull)
            },
        ) {
            filter { eq("id", userId) }
        }
    }

    // Consulta las empresas gestoras aprobadas y activas para vinculación de recicladores
    override suspend fun getApprovedCompanies(query: String): Result<List<ApprovedCompany>> = runCatching {
        val cleanQuery = query.trim()
        val companies = postgrest.from("companies")
            .select(Columns.list("id", "name", "type")) {
                filter {
                    eq("status", "aprobado")
                    eq("is_active", true)
                    if (cleanQuery.isNotBlank()) {
                        ilike("name", "%$cleanQuery%")
                    }
                }
                order("name", Order.ASCENDING)
            }
            .decodeList<CompanySummaryDto>()

        companies.map { dto ->
            ApprovedCompany(
                id = dto.id,
                name = dto.name,
                type = formatCompanyType(dto.type),
            )
        }
    }

    // Actualiza nombre, teléfono, asociación y cédula opcional del reciclador en Supabase
    override suspend fun updateRecyclerProfile(
        fullName: String,
        phone: String,
        associationName: String?,
        idDocumentBytes: ByteArray?,
        idDocumentFileName: String?,
    ): Result<Profile> = runCatching {
        val userId = auth.currentUserOrNull()?.id
            ?: error("No existe una sesión activa para actualizar el perfil")

        val cleanName = fullName.trim()
        val cleanPhone = phone.replace(" ", "").trim()
        val cleanAssociation = associationName?.trim()?.takeIf { it.isNotBlank() }

        // Sube la nueva cédula en PDF al bucket institucional cuando el usuario adjunta un archivo
        val uploadedPdfUrl = if (idDocumentBytes != null && !idDocumentFileName.isNullOrBlank()) {
            val safeName = idDocumentFileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val path = "$userId/${System.currentTimeMillis()}_$safeName"
            val bucket = storage.from("institutional-docs")
            bucket.upload(path, idDocumentBytes) {
                upsert = true
            }
            bucket.publicUrl(path)
        } else {
            null
        }

        // Actualiza los datos base en public.profiles
        postgrest.from("profiles").update(
            buildJsonObject {
                put("full_name", cleanName)
                put("phone", cleanPhone)
            },
        ) {
            filter { eq("id", userId) }
        }

        // Comprueba si ya existe la fila en public.recyclers para actualizar sin sobreescribir empresa ni estado
        val existingRecycler = postgrest.from("recyclers")
            .select(Columns.list("profile_id")) {
                filter { eq("profile_id", userId) }
            }
            .decodeSingleOrNull<RecyclerDataDto>()

        if (existingRecycler != null) {
            val recyclerPatch = buildJsonObject {
                put("phone", cleanPhone)
                if (cleanAssociation != null) {
                    put("association_name", cleanAssociation)
                } else {
                    put("association_name", JsonNull)
                }
                if (uploadedPdfUrl != null) {
                    put("id_document_pdf_url", uploadedPdfUrl)
                }
            }
            postgrest.from("recyclers").update(recyclerPatch) {
                filter { eq("profile_id", userId) }
            }
        } else {
            postgrest.from("recyclers").insert(
                RecyclerApplicationDto(
                    profileId = userId,
                    phone = cleanPhone,
                    associationName = cleanAssociation,
                    companyId = null,
                    idDocumentPdfUrl = uploadedPdfUrl,
                    status = "pendiente",
                ),
            )
        }

        getProfile().getOrThrow()
    }

    // Traduce los códigos de tipo de empresa almacenados en Postgres a etiquetas legibles
    private fun formatCompanyType(types: List<String>): String {
        if (types.isEmpty()) return "Empresa gestora"
        return types.joinToString(" · ") { raw ->
            when (raw.trim().lowercase()) {
                "reciclaje" -> "Reciclaje"
                "aseo" -> "Aseo"
                "escombros" -> "Escombros"
                "asociacion", "asociación" -> "Asociación"
                "cooperativa" -> "Cooperativa"
                else -> raw.trim().replaceFirstChar { it.uppercase() }
            }
        }
    }
}
