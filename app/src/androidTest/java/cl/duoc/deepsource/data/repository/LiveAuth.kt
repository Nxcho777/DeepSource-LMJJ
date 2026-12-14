package cl.duoc.deepsource.data.repository

import cl.duoc.deepsource.data.auth.FirebaseAuthRepository
import cl.duoc.deepsource.data.auth.Session
import androidx.test.platform.app.InstrumentationRegistry
import cl.duoc.deepsource.domain.model.User
import cl.duoc.deepsource.domain.model.UserRole

internal suspend fun liveAdmin(auth: FirebaseAuthRepository): User {
    val args = InstrumentationRegistry.getArguments()
    auth.signOut()
    auth.signIn(checkNotNull(args.getString("eftTestEmail")), checkNotNull(args.getString("eftTestPassword")))
    val user = (auth.session.value as Session.Verified).user
    check(user.role == UserRole.ADMIN)
    return user
}
