package com.ecoruta.app.features.profile.presentation

// Pantallas de perfil del reciclador y de cambio de perfil desde el módulo reciclador
// Muestran sus datos ilustrativos, el estado del perfil y los roles activos de la cuenta

import android.net.Uri
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.ecoruta.app.R
import com.ecoruta.app.core.navigation.components.RecyclerTab
import com.ecoruta.app.core.navigation.components.recyclerTabs
import com.ecoruta.app.core.ui.components.EcoErrorMessage
import com.ecoruta.app.core.ui.components.EcoPrimaryButton
import com.ecoruta.app.core.ui.components.EcoRoleTabScreenLayout
import com.ecoruta.app.core.ui.theme.EcoAccent
import com.ecoruta.app.core.ui.theme.EcoBlack
import com.ecoruta.app.core.ui.theme.EcoFieldBackground
import com.ecoruta.app.core.ui.theme.EcoGreenSecondary
import com.ecoruta.app.core.ui.theme.EcoPrimary
import com.ecoruta.app.core.ui.theme.EcoRutaTheme
import com.ecoruta.app.core.ui.theme.EcoSubtitle
import com.ecoruta.app.core.ui.theme.EcoTextStyles
import com.ecoruta.app.core.ui.theme.EcoTitle
import com.ecoruta.app.core.ui.theme.EcoWhite
import com.ecoruta.app.features.profile.presentation.components.ChangeProfileActions
import com.ecoruta.app.features.profile.presentation.components.ChangeProfileContent
import com.ecoruta.app.features.profile.presentation.components.EditDataButton
import com.ecoruta.app.features.profile.presentation.components.ProfilePhotoSheet

// Datos que se muestran en el perfil del reciclador
data class RecyclerProfileDetails(
    val maskedPhone: String,
    val modality: RecyclerModality,
    val isApproved: Boolean = true,
    val associationName: String? = null,
    val companyName: String? = null,
)

// Acciones disponibles en el perfil del reciclador
data class RecyclerProfileActions(
    val onBack: () -> Unit = {},
    val onPhotoSelected: (Uri) -> Unit = {},
    val onRemovePhoto: () -> Unit = {},
    val onCameraUnavailable: () -> Unit = {},
    val onChangeProfile: () -> Unit = {},
    val onEditProfile: () -> Unit = {},
    val onSignOut: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onTabClick: (RecyclerTab) -> Unit = {},
)

// Perfil del reciclador con su tarjeta de identidad, datos de contacto, estado y acciones de cuenta
@Composable
fun RecyclerProfileScreen(
    profile: UserProfile,
    details: RecyclerProfileDetails,
    tabs: List<RecyclerTab>,
    actions: RecyclerProfileActions,
    localPhoto: Uri? = null,
    isSigningOut: Boolean = false,
    isUpdatingPhoto: Boolean = false,
    isLoading: Boolean = false,
    hasError: Boolean = false,
    @StringRes photoErrorRes: Int? = null,
) {
    var showPhotoSheet by rememberSaveable { mutableStateOf(false) }
    if (showPhotoSheet && !isLoading && !hasError) {
        ProfilePhotoSheet(
            hasPhoto = localPhoto != null || profile.photoUrl != null,
            onPhotoSelected = actions.onPhotoSelected,
            onRemovePhoto = actions.onRemovePhoto,
            onCameraUnavailable = actions.onCameraUnavailable,
            onDismiss = { showPhotoSheet = false },
        )
    }
    EcoRoleTabScreenLayout(
        items = tabs,
        selectedTab = RecyclerTab.PROFILE,
        onTabClick = actions.onTabClick,
        onBack = actions.onBack,
        bottomActions = {
            if (!isLoading && !hasError) {
                AccountButton(
                    text = stringResource(R.string.profile_change_profile),
                    iconRes = R.drawable.ic_nav_user,
                    background = EcoAccent,
                    content = EcoBlack,
                    onClick = actions.onChangeProfile,
                )
                EditDataButton(onClick = actions.onEditProfile)
            }
            AccountButton(
                text = stringResource(if (isSigningOut) R.string.profile_signing_out else R.string.home_logout),
                iconRes = R.drawable.ic_profile_logout,
                background = EcoFieldBackground,
                content = EcoPrimary,
                onClick = { if (!isSigningOut) actions.onSignOut() },
            )
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.recycler_profile_title), style = EcoTextStyles.Title, color = EcoTitle)
            Text(stringResource(R.string.recycler_profile_description), style = EcoTextStyles.Subtitle, color = EcoSubtitle)
        }
        when {
            isLoading -> Box(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 48.dp),
                contentAlignment = Alignment.Center,
            ) { CircularProgressIndicator(color = EcoPrimary) }

            hasError -> Column(
                modifier = Modifier.padding(top = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                EcoErrorMessage(text = stringResource(R.string.profile_load_error))
                EcoPrimaryButton(text = stringResource(R.string.action_retry), onClick = actions.onRetry)
            }

            else -> {
                UserCard(
                    profile = profile,
                    localPhoto = localPhoto,
                    isUpdatingPhoto = isUpdatingPhoto,
                    onChangePhoto = { showPhotoSheet = true },
                    footer = profile.email.ifBlank { stringResource(R.string.recycler_profile_illustrative) },
                )
                photoErrorRes?.let { EcoErrorMessage(text = stringResource(it)) }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(EcoFieldBackground)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    ProfileDetailRow(R.drawable.ic_phone, stringResource(R.string.registration_phone_label), details.maskedPhone)
                    ProfileDetailRow(
                        R.drawable.ic_nav_user,
                        stringResource(R.string.recycler_profile_modality),
                        stringResource(
                            if (details.modality == RecyclerModality.INDEPENDENT) R.string.registration_type_independent else R.string.registration_type_company_recycler,
                        ),
                    )
                    details.companyName?.takeIf { it.isNotBlank() }?.let { companyName ->
                        ProfileDetailRow(
                            R.drawable.ic_building,
                            stringResource(R.string.recycler_edit_profile_company_label),
                            companyName,
                        )
                    }
                    details.associationName?.takeIf { it.isNotBlank() }?.let { associationName ->
                        ProfileDetailRow(
                            R.drawable.ic_profile_users,
                            stringResource(R.string.recycler_edit_profile_association_label),
                            associationName,
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(EcoFieldBackground)
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(EcoWhite),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(painterResource(R.drawable.ic_circle_check), contentDescription = null, tint = EcoGreenSecondary, modifier = Modifier.size(20.dp))
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.recycler_profile_status), style = EcoTextStyles.FieldLabel, color = EcoSubtitle)
                        Text(
                            stringResource(if (details.isApproved) R.string.recycler_profile_approved else R.string.recycler_sent_status),
                            style = EcoTextStyles.ButtonText,
                            color = EcoGreenSecondary,
                        )
                    }
                }
            }
        }
    }
}

// Dato del perfil con icono, etiqueta y valor
@Composable
internal fun ProfileDetailRow(@DrawableRes iconRes: Int, label: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(painterResource(iconRes), contentDescription = null, tint = EcoGreenSecondary, modifier = Modifier.size(20.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, style = EcoTextStyles.FieldLabel, color = EcoSubtitle)
            Text(value, style = EcoTextStyles.Subtitle, color = EcoTitle)
        }
    }
}

// Botón de acción de cuenta con icono a la izquierda del texto
@Composable
internal fun AccountButton(text: String, @DrawableRes iconRes: Int, background: Color, content: Color, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(background)
            .clickable(role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
    ) {
        Icon(painterResource(iconRes), contentDescription = null, tint = content, modifier = Modifier.size(20.dp))
        Text(text, style = if (background == EcoAccent) EcoTextStyles.ButtonText else EcoTextStyles.LinkText, color = content)
    }
}

// Cambio de perfil dentro del módulo reciclador, con la barra inferior del reciclador
@Composable
fun RecyclerChangeProfileScreen(
    profile: UserProfile,
    actions: ChangeProfileActions,
    onTabClick: (RecyclerTab) -> Unit,
    tabs: List<RecyclerTab>,
    isSwitching: Boolean = false,
    @StringRes switchErrorRes: Int? = null,
    isLoading: Boolean = false,
    hasError: Boolean = false,
) {
    EcoRoleTabScreenLayout(
        items = tabs,
        selectedTab = RecyclerTab.PROFILE,
        onTabClick = onTabClick,
        onBack = actions.onBack,
        compactHeader = true,
        contentSpacing = 20.dp,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.change_profile_title), style = EcoTextStyles.Title, color = EcoTitle)
            Text(stringResource(R.string.change_profile_description), style = EcoTextStyles.Subtitle, color = EcoSubtitle)
        }
        when {
            isLoading -> Box(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 40.dp),
                contentAlignment = Alignment.Center,
            ) { CircularProgressIndicator(color = EcoPrimary) }

            hasError -> Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                EcoErrorMessage(text = stringResource(R.string.profile_load_error))
                EcoPrimaryButton(text = stringResource(R.string.action_retry), onClick = actions.onRetry)
            }

            else -> ChangeProfileContent(
                profile = profile,
                actions = actions,
                isSwitching = isSwitching,
                switchErrorRes = switchErrorRes,
            )
        }
    }
}

// Perfil ilustrativo del reciclador usado en el modo diseño y en las previsualizaciones
val SampleRecyclerProfile = UserProfile(
    fullName = "Reciclador de ejemplo",
    role = UserRole.RECICLADOR,
    city = "Tuluá",
    email = "reciclador@ecoruta.co",
    approvedRoles = setOf(UserRole.RECICLADOR, UserRole.CIUDADANO),
)

// Datos de contacto y modalidad ilustrativos del reciclador
val SampleRecyclerDetails = RecyclerProfileDetails(
    maskedPhone = "3•• ••• ••42",
    modality = RecyclerModality.COMPANY_LINKED,
)

@Preview(name = "Perfil del reciclador", widthDp = 393, heightDp = 852)
@Composable
private fun RecyclerProfilePreview() {
    EcoRutaTheme {
        RecyclerProfileScreen(profile = SampleRecyclerProfile, details = SampleRecyclerDetails, tabs = recyclerTabs(isCompanyLinked = false), actions = RecyclerProfileActions())
    }
}

@Preview(name = "Cambiar perfil · Reciclador", widthDp = 393, heightDp = 852)
@Composable
private fun RecyclerChangeProfilePreview() {
    EcoRutaTheme {
        RecyclerChangeProfileScreen(profile = SampleRecyclerProfile, actions = ChangeProfileActions(), onTabClick = {}, tabs = recyclerTabs(isCompanyLinked = false))
    }
}
