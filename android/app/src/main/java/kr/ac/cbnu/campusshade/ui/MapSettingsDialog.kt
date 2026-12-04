package kr.ac.cbnu.campusshade.ui

import android.widget.ScrollView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import kr.ac.cbnu.campusshade.databinding.SheetMapSettingsBinding

/**
 * The map settings (picture cards, [MapSettingsPanel]) in a bottom sheet
 * opened by the round layers button under the search box.
 */
class MapSettingsDialog(activity: AppCompatActivity, button: android.view.View) {
    private val sheet = SheetMapSettingsBinding.inflate(activity.layoutInflater)
    val panel = MapSettingsPanel(sheet)
    private val dialog = BottomSheetDialog(activity).apply {
        // 작은 화면에서도 모든 카드에 닿게 스크롤로 감싼다.
        setContentView(ScrollView(activity).apply { addView(sheet.root) })
        behavior.state = BottomSheetBehavior.STATE_EXPANDED
        behavior.skipCollapsed = true
    }

    init {
        button.setOnClickListener { dialog.show() }
    }

    fun dismiss() = dialog.dismiss()
}
