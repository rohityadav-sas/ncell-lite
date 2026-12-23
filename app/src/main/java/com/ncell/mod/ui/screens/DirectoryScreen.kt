package com.ncell.mod.ui.screens

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import com.ncell.mod.ui.*

/** Clean, searchable Emergency Services and Toll Free Numbers directory. */
class DirectoryScreen(app: AppNavigator, private val emergency: Boolean) : Screen(app) {

    private data class Entry(val name: String, val number: String, val tag: String, val accent: Int)

    private val entries: List<Entry> = if (emergency) listOf(
        Entry("Nepal Police", "100", "PL", 0xFF1E40AF.toInt()),
        Entry("Fire Support", "101", "FS", 0xFFDC2626.toInt()),
        Entry("Ambulance Support", "102", "AM", 0xFF059669.toInt()),
        Entry("Traffic Support", "103", "TR", 0xFFD97706.toInt()),
        Entry("Missing Child Response", "104", "MC", 0xFF7C3AED.toInt()),
        Entry("CIAA Helpline", "107", "CI", 0xFF334155.toInt()),
        Entry("Child Helpline", "1098", "CH", 0xFFDB2777.toInt()),
        Entry("Hello Sarkar", "1111", "HS", 0xFF2563EB.toInt()),
        Entry("Ministry of Home Affairs", "1112", "MH", 0xFF475569.toInt()),
        Entry("Armed Police Force", "1114", "AP", 0xFF1D4ED8.toInt()),
        Entry("Tourist Police", "1144", "TP", 0xFF0284C7.toInt()),
        Entry("Women Helpline", "1145", "WH", 0xFFBE185D.toInt()),
        Entry("National ID & Civil Reg.", "1147", "ID", 0xFF4F46E5.toInt()),
        Entry("Weather & Flood", "1155", "WF", 0xFF0369A1.toInt()),
        Entry("Nepal Veterinary Assoc.", "1159", "NV", 0xFF15803D.toInt()),
        Entry("Patan Mental Hospital", "1166", "PM", 0xFF0D9488.toInt()),
        Entry("Army Search & Rescue", "1191", "AR", 0xFF166534.toInt()),
        Entry("Disaster Hotline", "1234", "DH", 0xFFB91C1C.toInt()),
    ) else listOf(
        Entry("eSewa Pvt. Ltd.", "18102102121", "eS", 0xFF56A626.toInt()),
        Entry("Khalti Pvt. Ltd.", "18102102102", "Kh", 0xFF5B2D90.toInt()),
        Entry("IME Digital Solution", "18102161616", "IM", 0xFFE32131.toInt()),
        Entry("Fonepay Payment Service", "18102134244", "FP", 0xFFD11123.toInt()),
        Entry("NIC Asia Bank Ltd", "18102177771", "NA", 0xFFE71934.toInt()),
        Entry("Nabil Bank Limited", "18102162245", "NB", 0xFF16723B.toInt()),
        Entry("Everest Bank Limited", "18102171718", "EB", 0xFFAF1724.toInt()),
        Entry("Sanima Bank", "18102123111", "SB", 0xFF10644A.toInt()),
        Entry("Unilever Nepal Ltd", "18102000011", "UN", 0xFF1F4FBF.toInt()),
        Entry("Right Path Career", "18102000345", "RP", 0xFF154298.toInt()),
    )

    private fun dial(number: String) {
        try {
            ctx.startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)))
        } catch (_: ActivityNotFoundException) {
            Ui.toast(ctx, "No dialer available")
        }
    }

    private fun softTint(color: Int): Int = Color.argb(26, Color.red(color), Color.green(color), Color.blue(color))

    private fun buildRow(entry: Entry): View {
        val btnColor = if (emergency) 0xFFD81B60.toInt() else Theme.PURPLE
        val card = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
            background = Theme.ripple(Theme.roundRect(ctx, Theme.WHITE, 14f, Theme.CARD_BORDER, 1f))
            elevation = Theme.dpF(ctx, 0.8f)
            setPadding(Theme.dp(ctx, 13f), Theme.dp(ctx, 12f), Theme.dp(ctx, 13f), Theme.dp(ctx, 12f))
            isClickable = true
            Ui.attachPressScale(this)
            setOnClickListener { dial(entry.number) }
        }

        // Soft tinted monogram / icon badge
        val badgeSz = Theme.dp(ctx, 40f)
        val badge = FrameLayout(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(badgeSz, badgeSz)
            background = Theme.roundRect(ctx, softTint(entry.accent), 11f)
            addView(
                Ui.tv(ctx, entry.tag, 13.5f, entry.accent, weight = FontWeight.SEMIBOLD, maxLines = 1).apply {
                    gravity = Gravity.CENTER
                },
                FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
            )
        }
        card.addView(badge)
        card.addView(Ui.spacer(ctx, wDp = 12f))

        card.addView(
            Ui.vBox(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                addView(Ui.tv(ctx, entry.name, 14.5f, Theme.TEXT_PRIMARY, weight = FontWeight.MEDIUM, maxLines = 1))
                addView(Ui.spacer(ctx, 2.5f))
                addView(Ui.tv(ctx, entry.number, 13f, if (emergency) 0xFFD81B60.toInt() else Theme.TEXT_SECONDARY, weight = FontWeight.SEMIBOLD, maxLines = 1))
            },
        )
        card.addView(Ui.spacer(ctx, wDp = 8f))

        val iconPx = Theme.dp(ctx, 14f)
        val callBtn = Ui.tv(ctx, "Call", 13f, Theme.WHITE, weight = FontWeight.SEMIBOLD).apply {
            val mark = IconDrawables.get(ctx, IconType.PHONE, Theme.WHITE)
            mark?.setBounds(0, 0, iconPx, iconPx)
            setCompoundDrawablesRelative(mark, null, null, null)
            compoundDrawablePadding = Theme.dp(ctx, 5f)
            gravity = Gravity.CENTER
            background = Theme.ripple(Theme.roundRect(ctx, btnColor, 10f), 0x33FFFFFF)
            setPadding(Theme.dp(ctx, 13f), 0, Theme.dp(ctx, 13f), 0)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Theme.dp(ctx, 34f))
            contentDescription = "Call ${entry.name}, ${entry.number}"
            isClickable = true
            Ui.attachPressScale(this)
            setOnClickListener { dial(entry.number) }
        }
        card.addView(callBtn)
        return card
    }

    override fun buildView(): View {
        val root = Ui.vBox(ctx).apply {
            setBackgroundColor(Theme.PAGE_BG)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        root.addView(Ui.topBar(ctx, if (emergency) "Emergency Services" else "Toll Free Numbers", onBack = { app.pop() }))
        root.addView(Ui.hDivider(ctx))

        val listBox = Ui.vBox(ctx).apply {
            clipToPadding = false
            clipChildren = false
            setPadding(Theme.dp(ctx, 15f), Theme.dp(ctx, 12f), Theme.dp(ctx, 15f), Theme.dp(ctx, 24f))
        }
        val scroll = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            clipChildren = false
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            addView(listBox)
        }

        val clearBtn = FrameLayout(ctx).apply {
            val sz = Theme.dp(ctx, 28f)
            layoutParams = LinearLayout.LayoutParams(sz, sz)
            background = Theme.ripple(Theme.circle(ctx, Color.TRANSPARENT))
            visibility = View.GONE
            isClickable = true
            addView(
                Ui.iconView(ctx, IconType.CLOSE, Theme.TEXT_SECONDARY, 15f),
                FrameLayout.LayoutParams(Theme.dp(ctx, 15f), Theme.dp(ctx, 15f), Gravity.CENTER),
            )
        }

        fun render(raw: String) {
            val q = raw.trim()
            clearBtn.visibility = if (q.isNotEmpty()) View.VISIBLE else View.GONE
            listBox.removeAllViews()
            scroll.scrollTo(0, 0)
            val matches = if (q.isEmpty()) entries else entries.filter {
                it.name.contains(q, true) || it.number.contains(q, true)
            }
            if (matches.isEmpty()) {
                listBox.addView(Ui.emptyView(ctx, "No matching numbers for \"$q\""))
                return
            }
            listBox.addCards(matches, 10f, ::buildRow)
        }

        val searchIn = EditText(ctx).apply {
            hint = if (emergency) "Search emergency service or code..." else "Search organization or toll-free number..."
            inputType = InputType.TYPE_CLASS_TEXT
            textSize = 14f
            typeface = Theme.font(ctx, FontWeight.REGULAR)
            setTextColor(Theme.TEXT_PRIMARY)
            setHintTextColor(Theme.TEXT_MUTED)
            background = null
            maxLines = 1
            isSingleLine = true
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) = render(s?.toString().orEmpty())
            })
        }
        clearBtn.setOnClickListener { searchIn.setText("") }

        val searchWrap = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
            setBackgroundColor(Theme.WHITE)
            setPadding(Theme.dp(ctx, 16f), Theme.dp(ctx, 10f), Theme.dp(ctx, 16f), Theme.dp(ctx, 10f))
            val pill = Ui.hBox(ctx, Gravity.CENTER_VERTICAL).apply {
                background = Theme.roundRect(ctx, 0xFFF4F2F8.toInt(), 12f)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Theme.dp(ctx, 38f))
                setPadding(Theme.dp(ctx, 12f), 0, Theme.dp(ctx, 6f), 0)
                addView(Ui.iconView(ctx, IconType.SEARCH, Theme.TEXT_MUTED, 16.5f))
                addView(Ui.spacer(ctx, wDp = 8f))
                addView(searchIn)
                addView(clearBtn)
            }
            addView(pill)
        }
        root.addView(searchWrap)
        root.addView(Ui.hDivider(ctx))
        root.addView(scroll)

        render("")
        return root
    }
}
