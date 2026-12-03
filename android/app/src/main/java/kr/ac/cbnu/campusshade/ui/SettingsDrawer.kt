package kr.ac.cbnu.campusshade.ui

import android.view.View
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.GravityCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.drawerlayout.widget.DrawerLayout
import kr.ac.cbnu.campusshade.databinding.ActivityMainBinding

/**
 * The settings menu that slides in from the left (≡ at the top left): the
 * map settings cards, folding the bottom bar, and collecting campus sensor
 * readings over BLE with its current status.
 */
class SettingsDrawer(activity: AppCompatActivity, binding: ActivityMainBinding) {
    private val drawer: DrawerLayout = binding.drawer
    private val content = binding.settingsDrawer
    val mapSettings = MapSettingsPanel(content.mapSettingsPanel)

    var onBottomBarCollapsedPicked: (Boolean) -> Unit = {}
    var onBleCollectPicked: (Boolean) -> Unit = {}

    // 열려 있을 때만 뒤로 가기로 닫는다.
    private val closeOnBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = close()
    }

    init {
        binding.menuButton.setOnClickListener { drawer.openDrawer(GravityCompat.START) }
        content.settingsCloseButton.setOnClickListener { close() }
        content.bottomBarSwitch.setOnCheckedChangeListener { _, checked -> onBottomBarCollapsedPicked(checked) }
        content.bleCollectSwitch.setOnCheckedChangeListener { _, checked -> onBleCollectPicked(checked) }
        activity.onBackPressedDispatcher.addCallback(activity, closeOnBack)
        // 지도를 왼쪽 끝에서 끌어도 메뉴가 열리지 않게, 닫혀 있을 때는 버튼으로만 연다.
        drawer.setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED)
        drawer.addDrawerListener(object : DrawerLayout.SimpleDrawerListener() {
            override fun onDrawerOpened(drawerView: View) {
                drawer.setDrawerLockMode(DrawerLayout.LOCK_MODE_UNLOCKED)
                closeOnBack.isEnabled = true
            }

            override fun onDrawerClosed(drawerView: View) {
                drawer.setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED)
                closeOnBack.isEnabled = false
            }
        })
        // 메뉴도 상태바·내비게이션바 아래까지 그려지므로 내용만 안쪽으로 민다.
        ViewCompat.setOnApplyWindowInsetsListener(content.root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left, bars.top, 0, bars.bottom)
            insets
        }
    }

    fun showBottomBarCollapsed(collapsed: Boolean) {
        if (content.bottomBarSwitch.isChecked != collapsed) content.bottomBarSwitch.isChecked = collapsed
    }

    fun showBleCollect(on: Boolean) {
        if (content.bleCollectSwitch.isChecked != on) content.bleCollectSwitch.isChecked = on
    }

    fun showBleStatus(text: String) {
        content.bleCollectNote.text = text
    }

    fun close() = drawer.closeDrawer(GravityCompat.START)
}
