package com.keiranhaas.fantasymatchupnotifications

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class OverlayPermissionActivity : Activity() {

    override fun onCreate(
        savedInstanceState: Bundle?
    ) {
        super.onCreate(savedInstanceState)

        val layout =
            LinearLayout(this).apply {

                orientation =
                    LinearLayout.VERTICAL

                setPadding(
                    40,
                    60,
                    40,
                    40
                )
            }

        val title =
            TextView(this).apply {

                text =
                    "Enable Live Score Overlay"

                textSize = 26f

                setTypeface(
                    null,
                    android.graphics.Typeface.BOLD
                )
            }

        val description =
            TextView(this).apply {

                text =
                    """
                    Fantasy Live Notifs uses a small overlay around your phone's camera cutout to show your live fantasy matchup score.

                    This requires Android's "Display over other apps" permission.

                    The overlay only appears while Live Tracking is enabled.
                    """.trimIndent()

                textSize = 17f

                setPadding(
                    0,
                    24,
                    0,
                    24
                )
            }

        val button =
            Button(this).apply {

                text =
                    "Enable Overlay"

                setOnClickListener {

                    val intent =
                        Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse(
                                "package:$packageName"
                            )
                        )

                    startActivity(intent)
                }
            }

        layout.addView(
            title
        )

        layout.addView(
            description
        )

        layout.addView(
            button
        )

        setContentView(
            layout
        )
    }

    override fun onResume() {

        super.onResume()

        if (
            Settings.canDrawOverlays(this)
        ) {
            finish()
        }
    }
}