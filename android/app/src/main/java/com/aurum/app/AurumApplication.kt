package com.aurum.app

import com.aurum.app.imaging.SampleGallery
import android.app.Application
import android.content.Context
import androidx.work.Configuration
import com.aurum.app.billing.FakeMembershipStore
import com.aurum.app.billing.MembershipStore
import com.aurum.app.billing.PlayBillingMembershipStore
import com.aurum.app.data.DraftStore
import com.aurum.app.data.Prefs
import com.aurum.app.data.PresetStore
import com.aurum.app.data.PrintStore
import com.aurum.app.data.AtelierDraftStore
import com.aurum.app.data.VideoDraftStore
import com.aurum.app.collage.AtelierPictures
import com.aurum.app.reminders.TrialReminder
import com.aurum.app.video.VideoPoster
import com.aurum.core.BrandConfig
import com.aurum.core.ContentCatalogs
import com.aurum.core.DropSchedule
import com.aurum.core.LookCatalog
import com.aurum.core.render.PixelRenderer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class AurumApplication : Application(), Configuration.Provider {
    lateinit var container: AppContainer
        private set

    /** WorkManager starts when the trial reminder first needs it, not with every launch. */
    override val workManagerConfiguration: Configuration get() = Configuration.Builder().build()

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

/** App-wide dependencies, built once from the shared catalogues in assets/. */
class AppContainer(context: Context) {
    private val app = context.applicationContext

    val catalog: LookCatalog = LookCatalog.decode(asset("looks/catalog.json"))
    val brand: BrandConfig = BrandConfig.decode(asset("brand/brand.json"))
    val drops: DropSchedule = ContentCatalogs.drops(asset("content/drops.json"))
    val renderer = PixelRenderer(catalog)
    /** Looks rendered over the bundled photos, for the Salon and onboarding. */
    val gallery = SampleGallery(app, renderer)

    val prefs = Prefs(app)
    val drafts = DraftStore(app, catalog, renderer)
    val videoPoster = VideoPoster(app, renderer)
    val videoDrafts = VideoDraftStore(app, catalog) { videoPoster.render(it, DraftStore.THUMBNAIL_SIZE) }
    /** Collages, carousels and 3D moves. */
    val atelierDrafts = AtelierDraftStore(app, AtelierPictures(app)::picture)
    val presets = PresetStore(app)
    val prints = PrintStore(app)

    /**
     * Debug and preview builds never talk to Google Play: purchases are simulated so the
     * paywall and export rules can be tried end to end.
     */
    val membership: MembershipStore =
        if (BuildConfig.SIMULATED_STORE) FakeMembershipStore(prefs) else PlayBillingMembershipStore(app, brand, prefs)

    /** Reminds the user two days before a free trial ends. */
    val trialReminder = TrialReminder(app)

    init {
        // Every answer from the store moves or cancels the reminder.
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch { membership.trial.collect(trialReminder::sync) }
    }

    /** Copy that can change without a release; bundled defaults, as on iOS. */
    val config = RemoteConfigValues()

    private fun asset(path: String): String = app.assets.open(path).bufferedReader(Charsets.UTF_8).use { it.readText() }
}

data class RemoteConfigValues(
    val paywallHeadline: String = "The whole atelier, unlocked.",
    val paywallBenefits: List<String> = listOf(
        "Every look, effect and sticker",
        "Photos without the 2048 px limit or the mark",
        "One look for a whole roll at once",
    ),
    val highlightedPlan: String = "yearly",
    val salonHeroCollection: String = "seasons",
    val termsUrl: String = "https://aurum.app/terms",
    val privacyUrl: String = "https://aurum.app/privacy",
)

val Context.container: AppContainer get() = (applicationContext as AurumApplication).container
