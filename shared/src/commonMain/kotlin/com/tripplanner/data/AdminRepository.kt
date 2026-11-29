package com.tripplanner.data

import com.tripplanner.model.User
import com.tripplanner.model.UserRole

/** Действия администратора: пользователи сервера и их роли. */
class AdminRepository(private val api: Api, private val session: SessionStore) {
    /** Пользователи сервера, от недавно зарегистрированных; [query] ищет по почте и имени. */
    suspend fun users(query: String?, limit: Int, offset: Int): List<User> = api.users(query, limit, offset)

    suspend fun setRole(userId: String, role: UserRole): User {
        val updated = api.setRole(userId, role.code)
        // Сменили роль самому себе — профиль на устройстве должен знать об этом сразу.
        if (updated.id == session.user.value?.id) session.saveUser(updated)
        return updated
    }
}
