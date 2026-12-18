package org.schabi.newpipe.slop

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import org.schabi.newpipe.R
import org.schabi.newpipe.util.ThemeHelper

/**
 * Shows the privacy statement (assets/slop/privacy.html = docs/privacy.html, verbatim) and is
 * the ONLY place where upload consent can be granted ("I agree").
 */
class SlopConsentActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeHelper.setTheme(this)
        super.onCreate(savedInstanceState)
        val viewOnly = intent.getBooleanExtra(EXTRA_VIEW_ONLY, true)
        title = getString(if (viewOnly) R.string.slop_privacy_title else R.string.slop_consent_title)

        val web = WebView(this).apply {
            settings.javaScriptEnabled = false
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            webViewClient = object : WebViewClient() {
                // no navigation away from the statement
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
            }
            loadUrl("file:///android_asset/" + SlopConsent.PRIVACY_ASSET)
        }

        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun button(text: Int, onClick: () -> Unit) = Button(this).apply {
            setText(text)
            setOnClickListener { onClick() }
            buttons.addView(this, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        if (viewOnly) {
            button(android.R.string.ok) { finish() }
        } else {
            button(R.string.slop_consent_decline) {
                setResult(Activity.RESULT_CANCELED)
                finish()
            }
            button(R.string.slop_consent_agree) {
                SlopConsent.grant(this)
                setResult(Activity.RESULT_OK)
                finish()
            }
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            addView(web, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(
                buttons,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            )
        }
        setContentView(root)
    }

    companion object {
        private const val EXTRA_VIEW_ONLY = "view_only"

        @JvmStatic
        fun intent(context: Context, viewOnly: Boolean): Intent =
            Intent(context, SlopConsentActivity::class.java).putExtra(EXTRA_VIEW_ONLY, viewOnly)
    }
}
