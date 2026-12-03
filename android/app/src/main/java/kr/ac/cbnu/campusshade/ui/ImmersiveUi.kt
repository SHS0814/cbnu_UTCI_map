package kr.ac.cbnu.campusshade.ui

import android.view.View
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import kr.ac.cbnu.campusshade.Edge
import kr.ac.cbnu.campusshade.Immersive
import kr.ac.cbnu.campusshade.databinding.ActivityMainBinding

/**
 * Immersive mode's look: every control floating over the map slides out
 * through its nearest screen edge while fading (and back the other way), and
 * a tiny attribution line stays. Starts shown on every app start; back while
 * hidden shows it again.
 */
class ImmersiveUi(activity: AppCompatActivity, private val binding: ActivityMainBinding) {
    var isHidden = false
        private set

    // 위는 검색창과 ≡, 아래는 선택 카드·정보 바·경로 시트, 좌우는 각 쪽의 카드·버튼
    private val parts: List<Pair<View, Edge>> = listOf(
        binding.searchContainer to Edge.TOP,
        binding.leftControls to Edge.LEFT,
        binding.rightControls to Edge.RIGHT,
        binding.selectionCard to Edge.BOTTOM,
        binding.infoCard to Edge.BOTTOM,
        binding.routeSheetInclude.root to Edge.BOTTOM,
    )

    private val showOnBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = show()
    }

    init {
        // 나중에 등록한 콜백이 먼저 불리므로, 숨김 중에는 검색 패널의 뒤로 가기보다 앞선다.
        activity.onBackPressedDispatcher.addCallback(activity, showOnBack)
    }

    fun hide() {
        if (isHidden) return
        isHidden = true
        showOnBack.isEnabled = Immersive.handlesBack(true)
        val root = binding.root
        val margin = (16 * root.resources.displayMetrics.density).toInt()
        val rootAt = IntArray(2).also { root.getLocationOnScreen(it) }
        parts.forEach { (view, edge) ->
            val at = IntArray(2).also { view.getLocationOnScreen(it) }
            // 지금 보이는 자리(이동 전) 기준으로 화면 밖까지의 거리를 잰다.
            val left = at[0] - rootAt[0] - view.translationX.toInt()
            val top = at[1] - rootAt[1] - view.translationY.toInt()
            val (dx, dy) = Immersive.offscreenOffset(
                edge, left, top, left + view.width, top + view.height, root.width, root.height, margin,
            )
            view.animate().cancel()
            view.animate().translationX(dx).translationY(dy).alpha(0f)
                .setDuration(DURATION_MS).setInterpolator(INTERPOLATOR).start()
        }
        binding.feltEdge.animate().alpha(0f).setDuration(DURATION_MS).start()
        binding.immersiveAttribution.visibility = View.VISIBLE
        binding.immersiveAttribution.animate().alpha(1f).setDuration(DURATION_MS).start()
        // 화면 밖으로 나간 컨트롤은 읽어 주기에서도 빼고, 남은 저작권 줄만 읽힌다.
        parts.forEach { (view, _) -> view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
    }

    fun show() {
        if (!isHidden) return
        isHidden = false
        showOnBack.isEnabled = Immersive.handlesBack(false)
        parts.forEach { (view, _) ->
            view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            view.animate().cancel()
            view.animate().translationX(0f).translationY(0f).alpha(1f)
                .setDuration(DURATION_MS).setInterpolator(INTERPOLATOR).start()
        }
        binding.feltEdge.animate().alpha(1f).setDuration(DURATION_MS).start()
        binding.immersiveAttribution.animate().alpha(0f).setDuration(DURATION_MS)
            .withEndAction { if (!isHidden) binding.immersiveAttribution.visibility = View.GONE }
            .start()
    }

    private companion object {
        const val DURATION_MS = 250L
        val INTERPOLATOR = FastOutSlowInInterpolator()
    }
}
