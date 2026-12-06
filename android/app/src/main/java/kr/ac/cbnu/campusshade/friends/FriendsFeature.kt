package kr.ac.cbnu.campusshade.friends

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.PointF
import android.location.Location
import android.os.Handler
import android.os.Looper
import android.text.InputFilter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import kr.ac.cbnu.campusshade.MainTab
import kr.ac.cbnu.campusshade.R
import kr.ac.cbnu.campusshade.databinding.ScreenFriendsBinding
import kr.ac.cbnu.campusshade.databinding.SheetFriendBinding
import kr.ac.cbnu.campusshade.map.MapLayers
import org.json.JSONObject
import org.maplibre.android.maps.MapLibreMap

/**
 * The 친구 tab and everything behind it: the ID, friend requests, the friend
 * list, my location sharing and the friends' dots on the map.
 *
 * Opt-in: until the user presses 시작하기 and picks a nickname there is no ID,
 * and then nothing here sends a request, runs a timer, adds a map layer or
 * asks for a permission. Making this object only keeps references; its
 * screen is inflated on the first visit to the tab and the preferences file
 * is read only after the activity has started.
 */
class FriendsFeature(private val activity: AppCompatActivity, private val host: Host) {
    interface Host {
        val tab: MainTab
        fun hasLocationPermission(): Boolean
        /** Ask for the foreground location permission; the answer comes back in [onPermissionResult]. */
        fun requestLocationPermission()
        /** Start the app's own location updates (and the puck) once permission is granted. */
        fun startLocation()
        fun lastLocation(): Location?
        fun map(): MapLibreMap?
        fun layers(): MapLayers?
        fun showScreen(root: View)
        /** Go to the map tab and centre on this point. */
        fun showOnMap(lat: Double, lon: Double)
        /** Route from where I am to this point, through the route sheet. */
        fun routeTo(name: String, lat: Double, lon: Double)
    }

    private val store = FriendAccountStore(activity)
    private val handler = Handler(Looper.getMainLooper())
    private var api: FriendApi? = null
    private var screen: ScreenFriendsBinding? = null
    private var sheet: BottomSheetDialog? = null

    /** Read from the preferences on the first start; null = no ID (the feature is off). */
    private var account: FriendAccount? = null
    private var loaded = false
    private var share = ShareState()
    private var friends: List<Friend> = emptyList()
    private var requests = FriendRequests(emptyList(), emptyList())
    private var foreground = false
    private var sending = false
    private var pendingShare = false
    private var awaitingPermission = false
    private var problem: Int? = null

    /** Called when the ID appears or goes away (start, sign-up, delete): the map settings show the 친구 위치 pair only while it is on. */
    var onActiveChanged: (Boolean) -> Unit = {}
    val isActive: Boolean get() = account != null

    /**
     * 지도 설정의 친구 위치 표시/숨김. 숨겨도 내 위치 공유와 친구 목록 갱신은 그대로 돈다;
     * 지도 점·이름과 점 누르기만 멈춘다. 다시 켜면 마지막 목록을 바로 그리고 새로 받아 온다.
     */
    var mapVisible: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            host.layers()?.friends?.setVisible(value)
            if (value) { showOnMap(); refreshFriends() }
        }

    private val tick = object : Runnable {
        override fun run() {
            onTick()
            if (shouldRun()) handler.postDelayed(this, FriendPolling.INTERVAL_MS)
        }
    }

    // ---- lifecycle ----

    fun onStart() {
        foreground = true
        // Off the start-up path: the (small, usually absent) preferences file is read after the first frame.
        handler.post {
            if (!loaded) {
                loaded = true
                account = store.account
                if (account != null) share = ShareState(on = store.sharing)
                if (account != null) onActiveChanged(true)
            }
            restartTick()
        }
    }

    fun onStop() {
        foreground = false
        handler.removeCallbacks(tick)
        api?.cancelAll()
        sending = false
    }

    fun dispose() {
        handler.removeCallbacksAndMessages(null)
        api?.cancelAll()
        sheet?.dismiss()
    }

    fun onTabChanged(tab: MainTab) {
        if (tab == MainTab.FRIENDS) ensureScreen()
        restartTick()
    }

    private fun shouldRun(): Boolean = account != null && foreground

    private fun restartTick() {
        handler.removeCallbacks(tick)
        if (shouldRun()) handler.post(tick)
    }

    private fun onTick() {
        val now = System.currentTimeMillis()
        // 스위치가 켜진 채 앱을 다시 열었을 때: 지도가 준비되면 위치 갱신부터 켠다.
        if (share.on && host.lastLocation() == null && host.hasLocationPermission()) host.startLocation()
        if (FriendPolling.shouldPoll(account != null, foreground, host.tab)) refreshFriends()
        if (host.tab == MainTab.FRIENDS && account != null) refreshRequests()
        maybeSend(now)
        render()
    }

    /** The app's location updates: send now if a share is on and the last send is old enough. */
    fun onLocation() {
        if (account == null || !share.on) return
        maybeSend(System.currentTimeMillis())
    }

    // ---- server ----

    private fun api(): FriendApi = api ?: FriendApi(activity).also { api = it }

    /** Common answers: 401 means the server no longer knows this ID (wipe it here too). */
    private fun handled(code: Int?): Boolean {
        when (code) {
            null -> showProblem(R.string.friends_network_error)
            401 -> if (account != null) { forget(); toast(R.string.friends_account_gone) }
            429 -> toast(R.string.friends_rate_limited)
            503 -> showProblem(R.string.friends_unavailable)
            else -> return false
        }
        return true
    }

    private fun refreshFriends() {
        val token = account?.token ?: return
        api().request("GET", "api/friends", token) { code, body ->
            if (code == 200 && body != null) {
                val list = FriendsJson.friends(body)
                friends = list.friends
                showProblem(null)
                showOnMap()
                render()
            } else if (code == 401) {
                handled(code)
            } else if (code == null || code == 503) {
                // 지도 탭에서는 조용히 넘어가고 친구 탭에서만 한 줄로 알린다.
                showProblem(if (code == null) R.string.friends_network_error else R.string.friends_unavailable)
            }
        }
    }

    private fun refreshRequests() {
        val token = account?.token ?: return
        api().request("GET", "api/friends/requests", token) { code, body ->
            if (code == 200 && body != null) {
                requests = FriendsJson.requests(body)
                render()
            }
        }
    }

    private fun refreshAll() {
        refreshFriends()
        refreshRequests()
    }

    private fun signUp(nickname: String) {
        api().request("POST", "api/friends/me", null, JSONObject().put("nickname", nickname).toString()) { code, body ->
            if (code == 201 && body != null) {
                val created = FriendsJson.account(body)
                store.account = created
                account = created
                loaded = true
                share = ShareState()
                showProblem(null)
                render()
                restartTick()
                onActiveChanged(true)
            } else if (!handled(code)) {
                toast(R.string.friends_unavailable)
            }
        }
    }

    // ---- my location ----

    private fun maybeSend(now: Long) {
        val token = account?.token ?: return
        if (sending || !share.shouldSend(now, foreground)) return
        val here = host.lastLocation() ?: return
        // 2분보다 오래된 위치는 보내지 않는다 (새 위치가 오면 그때 보낸다).
        if (here.time > 0 && now - here.time > STALE_FIX_MS) return
        sending = true
        val body = FriendsJson.locationBody(here.latitude, here.longitude, here.accuracy.toDouble())
        api().request("PUT", "api/friends/location", token, body) { code, _ ->
            sending = false
            val at = System.currentTimeMillis()
            when {
                // 보내는 사이에 스위치를 껐다: 늦게 닿은 이 위치도 서버에서 지운다.
                !share.on -> if (code == 200) api().request("DELETE", "api/friends/location", token) { _, _ -> }
                // 너무 잦음·네트워크 오류도 다음 차례(30초 뒤)에 다시 보낸다.
                code == 200 || code == 429 || code == null -> share = share.sent(at)
                else -> handled(code)
            }
        }
    }

    /** The switch was turned on: consent once, then the permission if needed, then share. */
    private fun turnShareOn() {
        pendingShare = true
        when (ShareFlow.next(store.consented, host.hasLocationPermission())) {
            ShareStep.ASK_CONSENT -> askConsent()
            ShareStep.ASK_PERMISSION -> { awaitingPermission = true; host.requestLocationPermission() }
            ShareStep.START -> startShare()
        }
    }

    private fun askConsent() {
        AlertDialog.Builder(activity)
            .setTitle(R.string.friends_consent_title)
            .setMessage(R.string.friends_consent)
            .setPositiveButton(R.string.friends_consent_agree) { _, _ ->
                store.consented = true
                turnShareOn()
            }
            .setNegativeButton(android.R.string.cancel, null)
            // 취소·뒤로 가기: 스위치는 꺼진 채로.
            .setOnCancelListener { pendingShare = false; render() }
            .setOnDismissListener { if (!store.consented) { pendingShare = false; render() } }
            .show()
    }

    /** The answer to [Host.requestLocationPermission]; false for a request this feature did not make. */
    fun onPermissionResult(granted: Boolean): Boolean {
        if (!awaitingPermission) return false
        awaitingPermission = false
        val wanted = pendingShare
        pendingShare = false
        if (granted && wanted) startShare() else if (!granted) toast(R.string.friends_location_denied)
        render()
        return true
    }

    private fun startShare() {
        pendingShare = false
        if (account == null) return
        host.startLocation()
        share = share.start()
        store.sharing = true
        render()
        maybeSend(System.currentTimeMillis())
        if (host.lastLocation() == null) toast(R.string.friends_no_fix)
    }

    private fun stopShare() {
        pendingShare = false
        share = share.stop()
        store.sharing = false
        render()
        account?.token?.let { api().request("DELETE", "api/friends/location", it) { code, _ -> if (code != 204) handled(code) } }
    }

    // ---- map ----

    private fun showOnMap() {
        val layers = host.layers() ?: return
        val now = System.currentTimeMillis()
        if (layers.friends == null && !FriendPolling.needsLayer(account != null, friends, now)) return
        layers.friendLayer().apply {
            setVisible(mapVisible)
            show(FriendsJson.geoJson(friends, now))
        }
    }

    /** The friend under a tap on the map; null while no friend layer exists. */
    fun friendAt(screen: PointF, slop: Float): Friend? {
        if (!mapVisible) return null
        val map = host.map() ?: return null
        val id = host.layers()?.friends?.friendAt(map, screen, slop) ?: return null
        return friends.firstOrNull { it.userId == id }
    }

    fun showSheet(friend: Friend) {
        val loc = friend.location ?: return
        val binding = SheetFriendBinding.inflate(activity.layoutInflater)
        binding.friendSheetName.text = friend.nickname
        binding.friendSheetUpdated.text = activity.getString(
            R.string.friends_sheet_updated, FriendsText.ago(loc.updatedAtMs, System.currentTimeMillis()), loc.accuracyM.toInt(),
        )
        val dialog = BottomSheetDialog(activity).apply { setContentView(binding.root) }
        binding.friendSheetRoute.setOnClickListener {
            dialog.dismiss()
            host.routeTo(friend.nickname, loc.lat, loc.lon)
        }
        sheet?.dismiss()
        sheet = dialog
        dialog.show()
    }

    // ---- the tab ----

    private fun ensureScreen() {
        if (screen != null) { render(); return }
        val stub = activity.findViewById<android.view.ViewStub>(R.id.friendsScreenStub) ?: return
        val binding = ScreenFriendsBinding.bind(stub.inflate())
        screen = binding
        host.showScreen(binding.root)
        binding.friendsStartButton.setOnClickListener { askNickname(null) }
        binding.friendsRenameButton.setOnClickListener { askNickname(account?.nickname) }
        binding.friendsCopyButton.setOnClickListener { copyCode() }
        binding.friendsShareCodeButton.setOnClickListener { shareCode() }
        binding.friendsNewCodeButton.setOnClickListener { confirmNewCode() }
        // 카드 어디를 눌러도 스위치처럼 (센서 탭의 "폰으로 센서 수집"과 같음).
        binding.friendsShareCard.setOnClickListener { binding.friendsShareSwitch.toggle() }
        binding.friendsAddButton.setOnClickListener { addFriend() }
        binding.friendsCodeInput.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE) { addFriend(); true } else false
        }
        binding.friendsDeleteButton.setOnClickListener { confirmDelete() }
        if (!loaded) {
            loaded = true
            account = store.account
            if (account != null) share = ShareState(on = store.sharing)
        }
        render()
    }

    private fun render() {
        val b = screen ?: return
        val me = account
        b.friendsIntro.visibility = if (me == null) View.VISIBLE else View.GONE
        b.friendsMain.visibility = if (me == null) View.GONE else View.VISIBLE
        if (me == null) return
        val now = System.currentTimeMillis()
        b.friendsMyName.text = me.nickname
        b.friendsMyCode.text = me.code
        renderShare(b)
        fillRequests(b.friendsIncoming, b.friendsIncomingTitle, requests.incoming, incoming = true)
        fillRequests(b.friendsOutgoing, b.friendsOutgoingTitle, requests.outgoing, incoming = false)
        fillFriends(b, now)
        b.friendsProblem.visibility = if (problem == null) View.GONE else View.VISIBLE
        problem?.let { b.friendsProblem.setText(it) }
    }

    // 스위치는 공유 상태로만 움직인다 (동의·권한 대화상자 중에는 켜 둔 채, 취소하면 꺼짐).
    private fun renderShare(b: ScreenFriendsBinding) {
        val on = share.on
        b.friendsShareSwitch.setOnCheckedChangeListener(null)
        b.friendsShareSwitch.isChecked = on || pendingShare
        b.friendsShareSwitch.setOnCheckedChangeListener { _, checked ->
            if (checked != share.on) if (checked) turnShareOn() else stopShare()
        }
        b.friendsShareStatus.setText(if (on) R.string.friends_share_on else R.string.friends_share_off)
        b.friendsShareCard.setBackgroundResource(if (on) R.drawable.bg_ui_card_on else R.drawable.bg_ui_card)
    }

    private fun showProblem(text: Int?) {
        if (problem == text) return
        problem = text
        render()
    }

    private fun row(container: LinearLayout, title: String, subtitle: String?, onTap: (() -> Unit)?): LinearLayout {
        val density = activity.resources.displayMetrics.density
        val line = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = (52 * density).toInt()
            setPadding((16 * density).toInt(), (4 * density).toInt(), (8 * density).toInt(), (4 * density).toInt())
            if (onTap != null) {
                setBackgroundResource(android.R.drawable.list_selector_background)
                setOnClickListener { onTap() }
            }
        }
        val text = TextView(activity).apply {
            // 굵은 이름과 회색 아래 줄 (친구·센서 탭 카드와 같은 모양)
            this.text = android.text.SpannableStringBuilder(title).apply {
                setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (subtitle != null) {
                    append("\n")
                    val start = length
                    append(subtitle)
                    setSpan(android.text.style.ForegroundColorSpan(ContextCompat.getColor(activity, R.color.ui_sub)), start, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    setSpan(android.text.style.RelativeSizeSpan(0.86f), start, length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
            textSize = 15f
            setLineSpacing(2 * density, 1f)
            setTextColor(ContextCompat.getColor(activity, R.color.ui_ink))
        }
        line.addView(text, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        container.addView(line, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        return line
    }

    private fun LinearLayout.addTextButton(label: Int, color: Int? = null, onClick: () -> Unit) {
        val button = MaterialButton(activity, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
            setText(label)
            isAllCaps = false
            letterSpacing = 0f
            setTextColor(ContextCompat.getColor(activity, color ?: R.color.ui_navy))
            setOnClickListener { onClick() }
        }
        addView(button, LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
    }

    private fun fillRequests(container: LinearLayout, title: TextView, rows: List<FriendRequest>, incoming: Boolean) {
        container.removeAllViews()
        title.visibility = if (rows.isEmpty()) View.GONE else View.VISIBLE
        container.visibility = title.visibility
        rows.forEach { request ->
            val line = row(container, request.nickname, if (incoming) null else activity.getString(R.string.friends_waiting), null)
            if (incoming) {
                line.addTextButton(R.string.friends_accept) { answerRequest(request, accept = true) }
                line.addTextButton(R.string.friends_decline, R.color.text_secondary) { answerRequest(request, accept = false) }
            } else {
                line.addTextButton(R.string.friends_cancel_request, R.color.text_secondary) { answerRequest(request, accept = false) }
            }
        }
    }

    private fun fillFriends(b: ScreenFriendsBinding, now: Long) {
        b.friendsList.removeAllViews()
        b.friendsListNote.visibility = if (friends.isEmpty()) View.VISIBLE else View.GONE
        friends.forEach { friend ->
            val loc = friend.location?.takeIf { FriendsText.isFresh(it.updatedAtMs, now) }
            val line = row(b.friendsList, friend.nickname, FriendsText.friendStatus(friend, now),
                loc?.let { { host.showOnMap(it.lat, it.lon); showSheet(friend) } })
            line.addTextButton(R.string.friends_unfriend, R.color.text_secondary) { confirmUnfriend(friend) }
        }
    }

    // ---- actions ----

    private fun askNickname(current: String?) {
        val input = EditText(activity).apply {
            setHint(R.string.friends_nickname_hint)
            setSingleLine()
            filters = arrayOf(InputFilter.LengthFilter(FriendsText.NICKNAME_MAX))
            current?.let { setText(it); setSelection(it.length) }
        }
        val pad = (20 * activity.resources.displayMetrics.density).toInt()
        val frame = FrameLayout(activity).apply { setPadding(pad, pad / 2, pad, 0); addView(input) }
        val dialog = AlertDialog.Builder(activity)
            .setTitle(if (current == null) R.string.friends_nickname_title else R.string.friends_rename)
            .setView(frame)
            .setPositiveButton(android.R.string.ok, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = FriendsText.cleanNickname(input.text.toString())
                if (name == null) {
                    input.error = activity.getString(R.string.friends_nickname_invalid)
                    return@setOnClickListener
                }
                dialog.dismiss()
                if (current == null) signUp(name) else rename(name)
            }
            input.requestFocus()
        }
        dialog.show()
    }

    private fun rename(name: String) {
        val me = account ?: return
        api().request("PATCH", "api/friends/me", me.token, JSONObject().put("nickname", name).toString()) { code, _ ->
            if (code == 200) {
                account = me.copy(nickname = name).also { store.account = it }
                render()
            } else handled(code)
        }
    }

    private fun copyCode() {
        val code = account?.code ?: return
        val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(activity.getString(R.string.friends_my_code_label), code))
        toast(R.string.friends_code_copied)
    }

    private fun shareCode() {
        val code = account?.code ?: return
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, activity.getString(R.string.friends_share_code_text, code))
        }
        activity.startActivity(Intent.createChooser(send, null))
    }

    private fun confirmNewCode() {
        AlertDialog.Builder(activity)
            .setTitle(R.string.friends_new_code)
            .setMessage(R.string.friends_new_code_confirm)
            .setPositiveButton(R.string.friends_new_code) { _, _ -> newCode() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun newCode() {
        val me = account ?: return
        api().request("POST", "api/friends/me/code", me.token) { code, body ->
            if (code == 200 && body != null) {
                account = me.copy(code = body.getString("code")).also { store.account = it }
                render()
            } else handled(code)
        }
    }

    private fun addFriend() {
        val b = screen ?: return
        val me = account ?: return
        val code = FriendsText.cleanCode(b.friendsCodeInput.text.toString())
        if (code.isEmpty()) return
        hideKeyboard(b.friendsCodeInput)
        api().request("POST", "api/friends/requests", me.token, JSONObject().put("code", code).toString()) { status, body ->
            val name = body?.optJSONObject("friend")?.optString("nickname").orEmpty()
            when (status) {
                200 -> {
                    b.friendsCodeInput.text = null
                    toast(when (body?.optString("status")) {
                        "accepted" -> activity.getString(R.string.friends_request_accepted, name)
                        "already_friends" -> activity.getString(R.string.friends_already, name)
                        else -> activity.getString(R.string.friends_request_sent, name)
                    })
                    refreshAll()
                }
                404 -> toast(R.string.friends_unknown_code)
                400 -> toast(R.string.friends_own_code)
                422 -> toast(R.string.friends_unknown_code)
                else -> handled(status)
            }
        }
    }

    private fun answerRequest(request: FriendRequest, accept: Boolean) {
        val me = account ?: return
        val path = if (accept) "api/friends/requests/${request.id}/accept" else "api/friends/requests/${request.id}/decline"
        api().request("POST", path, me.token) { code, _ ->
            if (code == 200 || code == 204 || code == 404) refreshAll() else handled(code)
        }
    }

    private fun confirmUnfriend(friend: Friend) {
        AlertDialog.Builder(activity)
            .setMessage(activity.getString(R.string.friends_unfriend_confirm, friend.nickname))
            .setPositiveButton(R.string.friends_unfriend) { _, _ ->
                val me = account ?: return@setPositiveButton
                api().request("DELETE", "api/friends/${friend.userId}", me.token) { code, _ ->
                    if (code == 204) {
                        friends = friends.filterNot { it.userId == friend.userId }
                        showOnMap()
                        render()
                        refreshAll()
                    } else handled(code)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun confirmDelete() {
        AlertDialog.Builder(activity)
            .setTitle(R.string.friends_delete_confirm_title)
            .setMessage(R.string.friends_delete_confirm)
            .setPositiveButton(R.string.friends_delete_yes) { _, _ -> deleteId() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun deleteId() {
        val me = account ?: return
        api().request("DELETE", "api/friends/me", me.token) { code, _ ->
            if (code == 204 || code == 401) {
                forget()
                toast(R.string.friends_deleted)
            } else {
                toast(R.string.friends_delete_failed)
            }
        }
    }

    /** Wipes the ID and everything that came with it from this phone; the feature is off again. */
    private fun forget() {
        handler.removeCallbacks(tick)
        api?.cancelAll()
        store.wipe()
        account = null
        share = ShareState()
        pendingShare = false
        friends = emptyList()
        requests = FriendRequests(emptyList(), emptyList())
        problem = null
        sending = false
        sheet?.dismiss()
        host.layers()?.dropFriends()
        render()
        onActiveChanged(false)
    }

    private fun hideKeyboard(view: View) {
        (activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(view.windowToken, 0)
        view.clearFocus()
    }

    private fun toast(text: Int) = Toast.makeText(activity, text, Toast.LENGTH_SHORT).show()
    private fun toast(text: String) = Toast.makeText(activity, text, Toast.LENGTH_SHORT).show()

    private companion object {
        const val STALE_FIX_MS = 2 * 60_000L
    }
}
