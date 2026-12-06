package com.ecoruta.app.di

// Módulo de inyección Dagger Hilt para vinculación de repositorios
// Asocia mediante @Binds cada interfaz abstracta con su clase concreta de datos

import com.ecoruta.app.features.auth.data.repository.AuthRepositoryImpl
import com.ecoruta.app.features.auth.domain.repository.AuthRepository
import com.ecoruta.app.features.bulky_waste.data.repository.BulkyWasteRepositoryImpl
import com.ecoruta.app.features.bulky_waste.domain.repository.BulkyWasteRepository
import com.ecoruta.app.features.circular_economy.data.repository.CircularEconomyRepositoryImpl
import com.ecoruta.app.features.circular_economy.domain.repository.CircularEconomyRepository
import com.ecoruta.app.features.education.data.repository.EducationRepositoryImpl
import com.ecoruta.app.features.education.domain.repository.EducationRepository
import com.ecoruta.app.features.gamification.data.repository.GamificationRepositoryImpl
import com.ecoruta.app.features.gamification.domain.repository.GamificationRepository
import com.ecoruta.app.features.notifications.data.repository.FcmTokenRepositoryImpl
import com.ecoruta.app.features.notifications.data.repository.NotificationsRepositoryImpl
import com.ecoruta.app.features.notifications.domain.repository.FcmTokenRepository
import com.ecoruta.app.features.notifications.domain.repository.NotificationsRepository
import com.ecoruta.app.features.profile.data.repository.ProfileRepositoryImpl
import com.ecoruta.app.features.profile.domain.repository.ProfileRepository
import com.ecoruta.app.features.reports.data.repository.ReportRepositoryImpl
import com.ecoruta.app.features.reports.domain.repository.ReportRepository
import com.ecoruta.app.features.routes.data.local.PreferredNeighborhoodPreferences
import com.ecoruta.app.features.routes.data.local.PreferredNeighborhoodStore
import com.ecoruta.app.features.routes.data.repository.NeighborhoodRouteRepositoryImpl
import com.ecoruta.app.features.routes.domain.repository.NeighborhoodRouteRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {

    // Vincula la interfaz de autenticación con la implementación de Supabase
    @Binds
    @Singleton
    abstract fun bindAuthRepository(
        impl: AuthRepositoryImpl
    ): AuthRepository

    // Vincula la interfaz de perfil y roles con la implementación de Supabase
    @Binds
    @Singleton
    abstract fun bindProfileRepository(
        impl: ProfileRepositoryImpl
    ): ProfileRepository

    // Vincula la interfaz de reportes ciudadanos con la implementación de Supabase
    @Binds
    @Singleton
    abstract fun bindReportRepository(
        impl: ReportRepositoryImpl
    ): ReportRepository

    // Vincula la interfaz de educación ambiental con la implementación de Supabase
    @Binds
    @Singleton
    abstract fun bindEducationRepository(
        impl: EducationRepositoryImpl
    ): EducationRepository

    // Vincula la interfaz de retiro de escombros y voluminosos con la implementación de Supabase
    @Binds
    @Singleton
    abstract fun bindBulkyWasteRepository(
        impl: BulkyWasteRepositoryImpl
    ): BulkyWasteRepository

    // Vincula la interfaz de gamificación, EcoPuntos y cupones con la implementación de Supabase
    @Binds
    @Singleton
    abstract fun bindGamificationRepository(
        impl: GamificationRepositoryImpl
    ): GamificationRepository

    // Vincula la interfaz de rutas y radar de proximidad con su implementación
    @Binds
    @Singleton
    abstract fun bindNeighborhoodRouteRepository(
        impl: NeighborhoodRouteRepositoryImpl
    ): NeighborhoodRouteRepository

    // Vincula las preferencias locales del barrio elegido para ingreso directo al mapa
    @Binds
    @Singleton
    abstract fun bindPreferredNeighborhoodPreferences(
        impl: PreferredNeighborhoodStore
    ): PreferredNeighborhoodPreferences

    @Binds
    @Singleton
    abstract fun bindFcmTokenRepository(
        implementation: FcmTokenRepositoryImpl
    ): FcmTokenRepository

    // Vincula la interfaz de bandeja de notificaciones y alertas Realtime con Supabase
    @Binds
    @Singleton
    abstract fun bindNotificationsRepository(
        impl: NotificationsRepositoryImpl
    ): NotificationsRepository

    // Vincula la interfaz de economía circular y reciclaje con la implementación de Supabase
    @Binds
    @Singleton
    abstract fun bindCircularEconomyRepository(
        impl: CircularEconomyRepositoryImpl
    ): CircularEconomyRepository
}
