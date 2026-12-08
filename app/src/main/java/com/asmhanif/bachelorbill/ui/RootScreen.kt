package com.asmhanif.bachelorbill.ui

import com.asmhanif.bachelorbill.data.GroupState
import com.asmhanif.bachelorbill.data.PersistedMeta

/** Which full-screen state the app is in once somebody is signed in. Pure function so it can be tested. */
enum class RootScreen { Splash, Welcome, FinishJoin, WaitingForGroup, Rejected, Deactivated, PendingApproval, Main }

fun rootScreen(ready: Boolean, ownerMatches: Boolean, meta: PersistedMeta, adding: Boolean, active: GroupState?): RootScreen = when {
    !ready || !ownerMatches -> RootScreen.Splash
    meta.groups.isEmpty() || adding -> RootScreen.Welcome
    active == null -> RootScreen.Splash
    // The group is on this phone but this account has no request in it (and the group's data is known).
    active.me == null && active.synced -> RootScreen.FinishJoin
    // Request sent / group being restored; the group's data may still be arriving.
    active.me == null -> RootScreen.WaitingForGroup
    active.isRejected -> RootScreen.Rejected
    active.isDeactivated -> RootScreen.Deactivated
    !active.isApproved -> RootScreen.PendingApproval
    else -> RootScreen.Main
}
