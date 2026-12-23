package com.ncell.mod.ui.screens

import android.text.InputType
import android.text.method.DigitsKeyListener
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.ncell.mod.api.AccountApi
import com.ncell.mod.api.SimApi
import com.ncell.mod.ui.Anim
import com.ncell.mod.ui.AppNavigator
import com.ncell.mod.ui.FontWeight
import com.ncell.mod.ui.Screen
import com.ncell.mod.ui.Theme
import com.ncell.mod.ui.Ui

class SimBlockScreen(app: AppNavigator) : Screen(app) {

    private var selectedDocType = "Citizenship"
    private var busy = false

    override fun buildView(): View {
        val root = Ui.vBox(ctx).apply {
            setBackgroundColor(Theme.PAGE_BG)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        root.addView(Ui.topBar(ctx, "SIM Block Request", onBack = { app.pop() }))
        root.addView(Ui.hDivider(ctx))

        val scroll = ScrollView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val body = Ui.vBox(ctx).apply {
            val p = Theme.dp(ctx, 16f)
            setPadding(p, p, p, p)
        }

        val warnCard = Ui.card(ctx, fill = Theme.RED_BG, borderColor = 0xFFFFCDD2.toInt(), padDp = 12f).apply {
            addView(
                Ui.tv(
                    ctx,
                    "Submitting a SIM Block trouble ticket requests Ncell to suspend your active SIM (${app.store.activeAccount()?.msisdn.orEmpty()}).",
                    13f,
                    Theme.RED,
                ),
            )
        }
        body.addView(warnCard)
        body.addView(Ui.spacer(ctx, 14f))

        val card = Ui.card(ctx)
        val reasonIn = Ui.outlinedInput(ctx, "e.g. Lost phone / Stolen SIM", InputType.TYPE_CLASS_TEXT, 160)
        val altIn = Ui.outlinedInput(ctx, "Alternate 10-digit contact number", InputType.TYPE_CLASS_PHONE, 14)
        val docIdIn = Ui.outlinedInput(ctx, "Document ID number", InputType.TYPE_CLASS_NUMBER, 40).apply {
            keyListener = DigitsKeyListener.getInstance("0123456789-")
        }
        val addrIn = Ui.outlinedInput(ctx, "Current contact address", InputType.TYPE_CLASS_TEXT, 120)

        card.addView(Ui.tv(ctx, "Reason", 13f, Theme.TEXT_SECONDARY, bold = true))
        card.addView(Ui.spacer(ctx, 6f))
        card.addView(reasonIn)
        card.addView(Ui.spacer(ctx, 12f))

        card.addView(Ui.tv(ctx, "Alternate Phone Number", 13f, Theme.TEXT_SECONDARY, bold = true))
        card.addView(Ui.spacer(ctx, 6f))
        card.addView(altIn)
        card.addView(Ui.spacer(ctx, 12f))

        card.addView(Ui.tv(ctx, "Identity Document Type", 13f, Theme.TEXT_SECONDARY, bold = true))
        card.addView(Ui.spacer(ctx, 6f))
        val docChips = Ui.hBox(ctx)
        val docTypes = listOf("Citizenship", "Passport", "License")
        fun renderDocChips() {
            docChips.removeAllViews()
            for ((i, dt) in docTypes.withIndex()) {
                val active = dt == selectedDocType
                docChips.addView(
                    Ui.tv(ctx, dt, 13f, if (active) Theme.WHITE else Theme.TEXT_PRIMARY, bold = active).apply {
                        background = Theme.roundRect(ctx, if (active) Theme.PURPLE else Theme.WHITE, 20f, if (active) Theme.PURPLE else Theme.INPUT_BORDER, 1f)
                        setPadding(Theme.dp(ctx, 14f), Theme.dp(ctx, 7f), Theme.dp(ctx, 14f), Theme.dp(ctx, 7f))
                        setOnClickListener {
                            selectedDocType = dt
                            renderDocChips()
                        }
                    },
                )
                if (i < docTypes.size - 1) docChips.addView(Ui.spacer(ctx, wDp = 8f))
            }
        }
        renderDocChips()
        card.addView(docChips)
        card.addView(Ui.spacer(ctx, 12f))

        card.addView(Ui.tv(ctx, "Document ID", 13f, Theme.TEXT_SECONDARY, bold = true))
        card.addView(Ui.spacer(ctx, 6f))
        card.addView(docIdIn)
        card.addView(Ui.spacer(ctx, 12f))

        card.addView(Ui.tv(ctx, "Address", 13f, Theme.TEXT_SECONDARY, bold = true))
        card.addView(Ui.spacer(ctx, 6f))
        card.addView(addrIn)
        card.addView(Ui.spacer(ctx, 18f))

        lateinit var submitBtn: TextView
        submitBtn = Ui.primaryButton(ctx, "Submit SIM Block Ticket", Theme.RED, 12f, 48f) {
            if (busy) return@primaryButton
            val reason = reasonIn.text.toString().trim()
            val alt = altIn.text.toString().trim()
            val docId = docIdIn.text.toString().trim()
            val addr = addrIn.text.toString().trim()
            if (reason.isEmpty() || alt.isEmpty() || docId.isEmpty() || addr.isEmpty()) {
                Anim.shake(card)
                Ui.toast(ctx, "Please fill all fields")
                return@primaryButton
            }
            app.showDialog(
                title = "Confirm SIM Block",
                message = "Submit a SIM Block trouble ticket for ${app.store.activeAccount()?.msisdn.orEmpty()}?",
                negativeLabel = "NO",
                positiveLabel = "YES",
            ) {
                busy = true
                launchWithLoader(
                    work = {
                        app.auth.authenticated { acc ->
                            val prof = AccountApi.profile(acc)
                            SimApi.submitSimBlock(acc, prof, reason, alt, selectedDocType, docId, addr)
                        }
                    },
                    onSuccess = { resp ->
                        busy = false
                        val inner = resp.optJSONObject("createTroubleTicketResponse")
                        val srId = inner?.optString("srId").orEmpty()
                        val orderId = inner?.optString("orderId").orEmpty()
                        val msg = buildString {
                            append("Your SIM Block request has been registered with Ncell.")
                            if (srId.isNotEmpty()) append("\nTicket ID: $srId")
                            if (orderId.isNotEmpty()) append("\nOrder ID: $orderId")
                        }
                        app.showDialog(
                            title = "Ticket Submitted",
                            message = msg,
                            negativeLabel = "",
                            positiveLabel = "OK",
                            onPositive = { app.pop() },
                        )
                    },
                    onError = { err ->
                        busy = false
                        app.showDialog("Failed", err.message ?: "Could not submit ticket", positiveLabel = "OK")
                    },
                    onCancel = { busy = false },
                )
            }
        }
        card.addView(submitBtn)
        body.addView(card)

        scroll.addView(body)
        root.addView(scroll)
        return root
    }
}
