package org.schabi.newpipe.slop

import android.app.Activity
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

    private val consentLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        // SlopConsentActivity stores consent itself; only reflect the state here
        if (result.resultCode == Activity.RESULT_OK || result.resultCode == Activity.RESULT_CANCELED) {
            refresh()
        }
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        addPreferencesFromResourceRegistry()

        findPreference<Preference>(SlopSettings.PRIVACY)?.setOnPreferenceClickListener {
            consentLauncher.launch(SlopConsentActivity.intent(requireContext(), viewOnly = true))
            true
        }

        findPreference<SwitchPreferenceCompat>(SlopSettings.UPLOAD_ENABLED)
            ?.setOnPreferenceChangeListener { _, newValue ->
                if (newValue == true) {
                    // never switch on directly: only the consent screen's "I agree" does that
                    consentLauncher.launch(SlopConsentActivity.intent(requireContext(), viewOnly = false))
                } else {
                    SlopConsent.revoke(requireContext())
                    refresh()
                }
                false
            }

        findPreference<Preference>(SlopSettings.RULES_INFO)?.setOnPreferenceClickListener {
            val app = requireContext().applicationContext
            if (SlopSettings.serverUrl(app) == null) {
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

        findPreference<Preference>(SlopSettings.RESET_TOKEN)?.setOnPreferenceClickListener {
            SlopSettings.resetInstallToken(requireContext())
            toast(getString(R.string.slop_install_token_reset))
            refresh()
            true
        }

        findPreference<Preference>(SlopSettings.DELETE_DATA)?.setOnPreferenceClickListener {
            val app = requireContext().applicationContext
            if (SlopSettings.serverUrl(app) == null) {
                toast(getString(R.string.slop_no_server))
                return@setOnPreferenceClickListener true
            }
            SlopRuleStore.executor.execute {
                val error = SlopReporter.requestDeletion(app)
                main.post {
                    toast(
                        if (error == null) {
                            app.getString(R.string.slop_delete_done)
                        } else {
                            app.getString(R.string.slop_delete_failed, error)
                        }
                    )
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
        val granted = SlopConsent.isGranted(ctx)
        findPreference<SwitchPreferenceCompat>(SlopSettings.UPLOAD_ENABLED)?.let {
            it.isChecked = granted
            it.setSummary(if (granted) R.string.slop_upload_enabled_summary_on else R.string.slop_upload_enabled_summary)
        }
        findPreference<Preference>(SlopSettings.RULES_INFO)?.summary = SlopRuleStore.engine(ctx).ruleSet.let {
            val source = if (SlopRuleStore.remoteActive) R.string.slop_rules_remote else R.string.slop_rules_bundled
            getString(R.string.slop_rules_info_summary, it.version.toInt(), getString(source))
        }
        findPreference<Preference>(SlopSettings.RESET_TOKEN)?.summary =
            SlopSettings.prefs(ctx).getString(SlopSettings.INSTALL_TOKEN, null)
                ?.let { getString(R.string.slop_install_token_summary, it) }
                ?: getString(R.string.slop_install_token_none)
    }

    private fun toast(msg: String) {
        context?.let { Toast.makeText(it, msg, Toast.LENGTH_LONG).show() }
    }
}
