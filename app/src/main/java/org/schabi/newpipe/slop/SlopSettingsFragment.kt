package org.schabi.newpipe.slop

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.preference.Preference
import androidx.preference.SwitchPreferenceCompat
import org.schabi.newpipe.R
import org.schabi.newpipe.settings.BasePreferenceFragment

class SlopSettingsFragment : BasePreferenceFragment() {
    private val main = Handler(Looper.getMainLooper())

    // SlopConsentActivity stores acceptance itself; only reflect the state here
    private val noticeLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        addPreferencesFromResourceRegistry()

        findPreference<Preference>(SlopSettings.PRIVACY)?.setOnPreferenceClickListener {
            noticeLauncher.launch(SlopConsentActivity.intent(requireContext(), viewOnly = true))
            true
        }

        findPreference<SwitchPreferenceCompat>(SlopSettings.FILTER_ENABLED)
            ?.setOnPreferenceChangeListener { _, newValue ->
                val ctx = requireContext()
                when {
                    newValue != true -> {
                        SlopConsent.disable(ctx)
                        refresh()
                        false
                    }

                    // the notice of this statement version was accepted before: just switch on
                    SlopConsent.isAccepted(ctx) -> true

                    else -> {
                        // only the notice screen's accept button switches it on
                        noticeLauncher.launch(SlopConsentActivity.intent(ctx, viewOnly = false))
                        false
                    }
                }
            }

        findPreference<Preference>(SlopSettings.RULES_INFO)?.setOnPreferenceClickListener {
            val app = requireContext().applicationContext
            if (SlopApi.baseUrl(app) == null) {
                toast(getString(R.string.slop_no_server))
                return@setOnPreferenceClickListener true
            }
            SlopRuleStore.executor.execute {
                val msg = when (val r = SlopRuleStore.update(app)) {
                    is SlopRuleStore.UpdateResult.Updated -> app.getString(R.string.slop_rules_updated, r.version)
                    is SlopRuleStore.UpdateResult.UpToDate -> app.getString(R.string.slop_rules_up_to_date, r.version)
                    is SlopRuleStore.UpdateResult.Failed -> app.getString(R.string.slop_rules_failed, r.reason)
                }
                main.post {
                    toast(msg)
                    refresh()
                }
            }
            true
        }
        refresh()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val ctx = context ?: return
        findPreference<SwitchPreferenceCompat>(SlopSettings.FILTER_ENABLED)?.let {
            // a stored "on" without an accepted notice of the current version counts as off
            it.isChecked = SlopSettings.filterEnabled(ctx)
        }
        findPreference<Preference>(SlopSettings.RULES_INFO)?.summary = SlopRuleStore.engine(ctx).ruleSet.let {
            val source = if (SlopRuleStore.remoteActive) R.string.slop_rules_remote else R.string.slop_rules_bundled
            getString(R.string.slop_rules_info_summary, it.version.toInt(), getString(source))
        }
    }

    private fun toast(msg: String) {
        context?.let { Toast.makeText(it, msg, Toast.LENGTH_LONG).show() }
    }
}
