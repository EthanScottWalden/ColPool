package io.github.ethanscottwalden.colpool.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import io.github.ethanscottwalden.colpool.ui.auth.AuthActions
import io.github.ethanscottwalden.colpool.ui.auth.AuthContent
import io.github.ethanscottwalden.colpool.ui.auth.AuthMode
import io.github.ethanscottwalden.colpool.ui.address.AddressSearchViewModel
import io.github.ethanscottwalden.colpool.ui.auth.AuthViewModel
import io.github.ethanscottwalden.colpool.ui.details.DetailsViewModel
import io.github.ethanscottwalden.colpool.ui.details.SeriesDetailsScreen
import io.github.ethanscottwalden.colpool.ui.hosting.HostRequestRules
import io.github.ethanscottwalden.colpool.ui.hosting.HostRequestsViewModel
import io.github.ethanscottwalden.colpool.ui.hosting.HostedSeriesDetailsScreen
import io.github.ethanscottwalden.colpool.ui.hosting.RequesterProfileScreen
import io.github.ethanscottwalden.colpool.ui.hosting.HostingTab
import io.github.ethanscottwalden.colpool.ui.hosting.HostingViewModel
import io.github.ethanscottwalden.colpool.ui.notifications.NotificationBannerHost
import io.github.ethanscottwalden.colpool.ui.shell.ProvideHeaderInset
import io.github.ethanscottwalden.colpool.ui.notifications.NotificationsTab
import io.github.ethanscottwalden.colpool.ui.notifications.NotificationsViewModel
import io.github.ethanscottwalden.colpool.ui.onboarding.OnboardingScreen
import io.github.ethanscottwalden.colpool.ui.onboarding.OnboardingViewModel
import io.github.ethanscottwalden.colpool.ui.profile.EditProfileViewModel
import io.github.ethanscottwalden.colpool.ui.profile.ProfileTab
import io.github.ethanscottwalden.colpool.ui.profile.ProfileViewModel
import io.github.ethanscottwalden.colpool.ui.search.SearchTab
import io.github.ethanscottwalden.colpool.ui.search.SearchViewModel
import io.github.ethanscottwalden.colpool.ui.series.CreateSeriesScreen
import io.github.ethanscottwalden.colpool.ui.series.CreateSeriesViewModel
import io.github.ethanscottwalden.colpool.ui.series.ReviewScreen
import io.github.ethanscottwalden.colpool.ui.series.ReviewViewModel
import io.github.ethanscottwalden.colpool.ui.session.SessionState
import io.github.ethanscottwalden.colpool.ui.session.SessionViewModel
import io.github.ethanscottwalden.colpool.ui.riding.RequestDetailsScreen
import io.github.ethanscottwalden.colpool.ui.riding.RidingTab
import io.github.ethanscottwalden.colpool.ui.riding.RidingViewModel
import io.github.ethanscottwalden.colpool.ui.shell.LoadingScreen
import io.github.ethanscottwalden.colpool.ui.shell.NOTIFICATIONS_TAB
import io.github.ethanscottwalden.colpool.ui.shell.SessionErrorScreen
import io.github.ethanscottwalden.colpool.ui.shell.StudentShell
import io.github.ethanscottwalden.colpool.ui.export.ExportScreen
import io.github.ethanscottwalden.colpool.ui.export.ExportViewModel

/** Picks the screen for the current [SessionState]. No navigation library yet. */
@Composable
fun ColPoolRoot(
    session: SessionViewModel,
    auth: AuthViewModel,
    onboarding: OnboardingViewModel,
    profile: ProfileViewModel,
    editProfile: EditProfileViewModel,
    addressSearch: AddressSearchViewModel,
    createSeries: CreateSeriesViewModel,
    review: ReviewViewModel,
    hosting: HostingViewModel,
    search: SearchViewModel,
    details: DetailsViewModel,
    hostRequests: HostRequestsViewModel,
    notifications: NotificationsViewModel,
    riding: RidingViewModel,
    export: ExportViewModel,
) {
    val state by session.state.collectAsState()
    val authState by auth.state.collectAsState()
    val hostingState by hosting.state.collectAsState()
    val searchState by search.state.collectAsState()
    val requestsState by hostRequests.state.collectAsState()
    val notificationsState by notifications.state.collectAsState()
    val ridingState by riding.state.collectAsState()
    // Requests with a pending day on the series the host still has active.
    // The per-row counts on the Hosting list come from the same rule, so they add up to the badge.
    val pendingBySeries = remember(requestsState.all, hostingState.series) {
        HostRequestRules.pendingBySeries(requestsState.all, hostingState.series.map { it.id })
    }
    val pendingBadge = remember(requestsState.all, hostingState.series) {
        HostRequestRules.pendingCount(requestsState.all, hostingState.series.map { it.id }.toSet())
    }
    val errorDetail by session.errorDetail.collectAsState()
    // No navigation library yet (ADR 0004): Create Series and the Review placeholder sit above the student shell.
    var creatingSeries by rememberSaveable { mutableStateOf(false) }
    var reviewDraftId by rememberSaveable { mutableStateOf<String?>(null) }
    // The Hosting tab starts the flow, so every way out of it lands back on Hosting (#33 replaces its placeholder).
    var shellTab by rememberSaveable { mutableStateOf(0) }

    // Returning from the details screen must land on the Hosting tab.
    LaunchedEffect(hostingState.selectedId) { if (hostingState.selectedId != null) shellTab = HOSTING_TAB }

    // The open hosted series listens to its own requests; closing it stops.
    LaunchedEffect(hostingState.selectedId) { hostingState.selectedId?.let { hostRequests.openSeries(it) } ?: hostRequests.closeSeries() }

    // Opening a series from Search fills the details; closing it forgets them.
    LaunchedEffect(searchState.openedSeriesId) {
        val r = searchState.results.firstOrNull { it.series.id == searchState.openedSeriesId }
        if (r != null) details.open(r.series, r.distanceTenths, searchState.hostNames[r.series.hostId], searchState.prefs, r.conflictDays) else details.reset()
    }

    LaunchedEffect(state) {
        if (state !is SessionState.SignedOut) auth.reset()
        // The export holds student emails: it lives only while the staff screen is open.
        if (state == SessionState.Staff) export.start() else export.reset()
        // Onboarding state (including the private address) never outlives the screen.
        if (state == SessionState.Onboarding) onboarding.loadOptions() else onboarding.reset()
        // Same for the own profile (address, email): loaded for the student shell only.
        if (state == SessionState.Search) profile.load() else { profile.reset(); editProfile.reset() }
        if (state == SessionState.Search) hosting.start() else hosting.reset()
        if (state == SessionState.Search) hostRequests.start() else hostRequests.reset()
        if (state == SessionState.Search) riding.start() else riding.reset()
        if (state == SessionState.Search) notifications.start() else notifications.reset()
        if (state != SessionState.Search) { search.reset(); details.reset() }
        if (state != SessionState.Search) { createSeries.reset(); review.reset(); creatingSeries = false; reviewDraftId = null; shellTab = 0 }
    }

    // The student shell (with its tabs) is what shows when no flow or details screen sits above it.
    val shellShowing = state == SessionState.Search && reviewDraftId == null && !creatingSeries && searchState.openedSeriesId == null && hostingState.selectedId == null && ridingState.selected == null
    // Opening the Notifications tab clears the badge and marks records read; leaving it ends the visit.
    LaunchedEffect(shellShowing, shellTab) { if (shellShowing && shellTab == NOTIFICATIONS_TAB) notifications.openTab() else notifications.closeTab() }

    ProvideHeaderInset {
    Box(Modifier.fillMaxSize()) {
    when (val s = state) {
        SessionState.Resolving -> LoadingScreen()
        is SessionState.SignedOut -> AuthContent(
            state = authState,
            notice = s.notice,
            actions = AuthActions(
                onMode = auth::setMode,
                onFirstName = auth::setFirstName,
                onLastName = auth::setLastName,
                onEmail = auth::setEmail,
                onPassword = auth::setPassword,
                onConsent = auth::setConsent,
                onSubmit = auth::submit,
            ),
        )
        SessionState.Onboarding -> OnboardingScreen(onboarding, addressSearch, onLogOut = { search.clearStoredPreferences(); session.logOut() })
        SessionState.Search -> when {
            reviewDraftId != null -> ReviewScreen(
                review, reviewDraftId!!,
                // Posted (or already posted): the form is done; show the Hosting tab.
                onPosted = { review.reset(); createSeries.reset(); reviewDraftId = null; creatingSeries = false },
                // Back to the form, kept as it was; the backend's errors, if any, show there too.
                onEdit = { review.reset(); createSeries.showReviewErrors(it.errors); reviewDraftId = null },
            )
            creatingSeries -> CreateSeriesScreen(
                createSeries, addressSearch,
                onReview = { reviewDraftId = it },
                onBack = { creatingSeries = false; createSeries.reset() },
            )
            searchState.openedSeriesId != null -> SeriesDetailsScreen(details, onBack = search::close, onSent = search::requestSent)
            ridingState.selected != null -> RequestDetailsScreen(riding)
            hostingState.selectedId != null && requestsState.opened != null -> RequesterProfileScreen(hostRequests)
            hostingState.selectedId != null -> HostedSeriesDetailsScreen(hosting, hostRequests)
            else -> StudentShell(
                initialTab = shellTab,
                hostingBadge = pendingBadge,
                notificationsBadge = notificationsState.unreadCount,
                selectedTab = shellTab,
                onTabSelected = { shellTab = it },
                notificationsTab = { NotificationsTab(notifications, modifier = it) },
                searchTab = { SearchTab(search, modifier = it) },
                profileTab = { ProfileTab(profile, editProfile, addressSearch, onLogOut = { search.clearStoredPreferences(); session.logOut() }, modifier = it) },
                ridingTab = { RidingTab(riding, modifier = it) },
                hostingTab = { HostingTab(hosting, onHostSeries = { createSeries.reset(); shellTab = HOSTING_TAB; creatingSeries = true }, modifier = it, pendingBySeries = pendingBySeries) },
            )
        }
        SessionState.Staff -> ExportScreen(export, onLogOut = { export.reset(); search.clearStoredPreferences(); session.logOut() })
        SessionState.Error -> SessionErrorScreen(onRetry = session::retry, onLogOut = { search.clearStoredPreferences(); session.logOut() }, detail = errorDetail)
    }
    // A new notification shows over any student screen; tapping it goes to the Notifications tab.
    if (state == SessionState.Search) NotificationBannerHost(
        notifications,
        onOpen = {
            // Create Series and Review keep what the student typed: the tap only closes the banner (the badge still shows).
            if (bannerTapOpensTab(creatingSeries, reviewDraftId)) {
                search.close(); hosting.close(); riding.close()
                shellTab = NOTIFICATIONS_TAB
            }
        },
        modifier = Modifier.align(Alignment.TopCenter),
    )
    }
    }
}

private const val HOSTING_TAB = 1

/** Tapping the banner opens the Notifications tab unless a form (Create Series, Review) is open. */
internal fun bannerTapOpensTab(creatingSeries: Boolean, reviewDraftId: String?): Boolean = !creatingSeries && reviewDraftId == null
