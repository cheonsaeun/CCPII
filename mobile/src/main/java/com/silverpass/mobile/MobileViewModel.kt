package com.silverpass.mobile

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.location.LocationManager
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.silverpass.core.data.DemoClock
import com.silverpass.core.model.QuietHours
import com.silverpass.core.model.TimeOfDay
import com.silverpass.core.sync.ApiResult
import com.silverpass.core.sync.CouponUseView
import com.silverpass.core.sync.DeviceAccount
import com.silverpass.core.sync.RemoteAccount
import com.silverpass.core.sync.SyncApi
import com.silverpass.core.sync.SyncCache
import com.silverpass.core.sync.VehicleView
import com.silverpass.core.sync.Place
import com.silverpass.core.sync.RouteOptionView
import com.silverpass.core.domain.TripChecker
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/** 화면 ID는 화면설계 문서와 같게 둔다. */
enum class Screen { M00_START, M01_SIGNUP, M04_HOME, M02_TIME, M02_ROAD, M03_VEHICLE, M07_PLAN, T01_COUPON, T02_USE, T03_DONE, M05_HISTORY }

enum class Dialog { NONE, PICK_START, PICK_END, PICK_DEPART, SAVE_FAILED, SAVE_CONFLICT, COUPON_EMPTY, REDEEM_FAILED, UNLINK_CONFIRM, DELETE_ACCOUNT, PLAN_SAVE, DEMO_TOOLS }

/** 주행 계획에서 주소를 고르는 칸 */
enum class PlanField { ORIGIN, DESTINATION }

data class UiState(
    val deviceAccounts: List<DeviceAccount> = emptyList(),
    val selectedId: String? = null,
    val checkingAccounts: Boolean = false,
    val accountCheckFailed: Boolean = false,
    val accountNotice: String? = null,
    val deleteTarget: DeviceAccount? = null,
    val account: RemoteAccount? = null,
    /** 서버에 마지막으로 붙은 결과. false면 마지막 저장값을 보여 주고 수정은 막는다(E02-03). */
    val online: Boolean = true,
    val lastSyncAt: Long? = null,
    val busy: Boolean = false,
    val message: String? = null,
    val stack: List<Screen> = listOf(Screen.M00_START),
    val signupName: String = "",
    /** 설정 화면에서 고치는 중인 값. '저장'을 눌러야 서버에 반영된다. */
    val draftStart: TimeOfDay = TimeOfDay.of(18),
    val draftEnd: TimeOfDay = TimeOfDay.of(6),
    val draftQuietOn: Boolean = true,
    val draftAvoidHighway: Boolean = false,
    val now: TimeOfDay = TimeOfDay.of(18, 30),
    /** T02에 들어올 때 만든 사용 건 ID. 완료 입력을 여러 번 눌러도 서버가 한 번만 차감한다. */
    val pendingRequestId: String? = null,
    val lastUse: CouponUseView? = null,
    /** 시간 조건에 해당하지 않을 때, 차량에서 자제 안내를 받았다고 사용자가 직접 확인한 경우 */
    val confirmedVehicleNotice: Boolean = false,
    val vehicles: List<VehicleView> = emptyList(),
    val pairingInput: String = "",
    val pairingMessage: String? = null,
    val pairingOk: Boolean = false,
    val unlinkTarget: VehicleView? = null,
    val fixedTime: TimeOfDay? = TimeOfDay.of(18, 30),
    val dialog: Dialog = Dialog.NONE,
    // ----- 주행 계획(M07) -----
    val planDayOffset: Int = 0,
    val planTime: TimeOfDay = TimeOfDay.of(10),
    val planOrigin: Place? = null,
    val planDestination: Place? = null,
    val planEditing: PlanField? = null,
    val planQuery: String = "",
    val planCandidates: List<Place> = emptyList(),
    val planRoutes: List<RouteOptionView> = emptyList(),
    val planMessage: String? = null,
    val locatingPlanField: PlanField? = null,
    val planLocationError: Pair<PlanField, String>? = null,
    val planSaveError: String? = null,
) {
    val screen get() = stack.last()

    fun accountLabel(account: DeviceAccount): String {
        val sameName = deviceAccounts.filter { it.name == account.name }
        return if (sameName.size > 1) "${account.name} (${sameName.indexOf(account) + 1})" else account.name
    }

    val couponsLeft get() = account?.coupons?.remaining ?: 0
    val history get() = account?.coupons?.uses.orEmpty()

    /** T01-01: 모바일의 시간 조건으로 할인권 이용 상황을 확인한다. */
    val inQuietHours get() = account?.quietHours?.let { now in it } == true

    val canUseCoupon get() = online && couponsLeft > 0 && (inQuietHours || confirmedVehicleNotice)

    /** 계획한 출발 시각(한국 시각, epoch ms). 오늘/내일 + 시각. */
    val planDepartAt: Long
        get() = LocalDate.now(KST).plusDays(planDayOffset.toLong()).atTime(planTime.hour, planTime.minute).atZone(KST).toInstant().toEpochMilli()

    /** 이미 지난 출발 시각(실제 시각 기준, 1분 여유). 서버도 지난 시각 계획은 받지 않는다. */
    val planInPast: Boolean get() = planDepartAt < System.currentTimeMillis() - 60_000

    /** 경로 옵션마다 운전 조건과 맞는지(M07-02). */
    fun evaluate(r: RouteOptionView): RouteEvaluation {
        val a = account
        val quiet = TripChecker.quietConflict(a?.quietHours, planDepartAt, r.durationS.toLong())
        val highway = a?.avoidHighway == true && r.highways.isNotEmpty()
        return RouteEvaluation(quiet, highway, TripChecker.timeOf(planDepartAt + r.durationS * 1000L), crossesDay(planDepartAt, r.durationS))
    }

    private fun crossesDay(depart: Long, durationS: Int): Boolean {
        val d0 = java.time.Instant.ofEpochMilli(depart).atZone(KST).toLocalDate()
        val d1 = java.time.Instant.ofEpochMilli(depart + durationS * 1000L).atZone(KST).toLocalDate()
        return d1 != d0
    }

    companion object {
        val KST: ZoneId = ZoneId.of("Asia/Seoul")
    }
}

data class RouteEvaluation(
    val quiet: TripChecker.QuietConflict?,
    val highwayConflict: Boolean,
    val arrival: TimeOfDay,
    val arrivesNextDay: Boolean,
) {
    val ok get() = quiet == null && !highwayConflict
}

/**
 * 시연용 입력. 한글 입력이 어려운 시연·E2E에서 누르면 검색까지 한다.
 * [showList]면 후보 목록을 보여 주고 사용자가 고르게 한다(장소 이름 검색 시연).
 */
enum class DemoPlace(val label: String, val query: String?, val place: Place?, val showList: Boolean = false) {
    HOME("시연: 성남시 수정구 시흥동", "성남시 수정구 시흥동", null),
    SOGANG("시연: '서강대학교' 검색", "서강대학교", null, showList = true),
    MORAN("시연: 모란역", null, Place("모란역", 37.4321, 127.1290)),
}

class MobileViewModel(app: Application) : AndroidViewModel(app) {
    private val api = SyncApi()
    private val cache = SyncCache(app, "silverpass-mobile")
    private val clock = DemoClock().apply { fixed = TimeOfDay.of(18, 30) }
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var accountRefresh: Job? = null
    private var planLookup: Job? = null

    private val token get() = _state.value.deviceAccounts.firstOrNull { it.id == _state.value.account?.id }?.token

    // ---------- 이동 ----------

    private fun push(s: Screen) = _state.update { it.copy(stack = it.stack + s, message = null) }

    fun back(): Boolean {
        val s = _state.value
        if (s.busy && (s.screen == Screen.M00_START || s.screen == Screen.M01_SIGNUP)) return true
        if (s.dialog != Dialog.NONE) {
            showDialog(Dialog.NONE)
            return true
        }
        if (s.stack.size <= 1) return false
        if (s.screen == Screen.M07_PLAN) cancelPlanLookup()
        val previous = s.stack.dropLast(1)
        if (previous.last() == Screen.M00_START) {
            switchAccount()
        } else {
            _state.update { it.copy(stack = previous, message = null) }
            refresh()
        }
        return true
    }

    fun home() {
        if (_state.value.screen == Screen.M07_PLAN) cancelPlanLookup()
        _state.update { it.copy(stack = listOf(Screen.M00_START, Screen.M04_HOME), pendingRequestId = null, message = null) }
        refresh()
    }

    fun showDialog(d: Dialog) = _state.update {
        if (it.busy && (it.dialog == Dialog.DELETE_ACCOUNT || it.dialog == Dialog.PLAN_SAVE)) it
        else it.copy(dialog = d, deleteTarget = if (d == Dialog.NONE) null else it.deleteTarget)
    }

    // ---------- M00 시작 · M01 간편 가입 ----------

    fun select(id: String) = _state.update {
        if (it.busy || it.checkingAccounts || it.deviceAccounts.none { account -> account.id == id }) it
        else it.copy(selectedId = id)
    }

    fun checkAccounts() {
        val s = _state.value
        if (s.screen != Screen.M00_START || s.checkingAccounts || s.busy || s.dialog != Dialog.NONE) return
        val stored = cache.deviceAccounts()
        val preferred = s.selectedId ?: cache.currentAccountId
        if (stored.isEmpty()) return
        _state.update { it.copy(deviceAccounts = emptyList(), checkingAccounts = true, accountCheckFailed = false) }
        accountRefresh = viewModelScope.launch {
            val checks = coroutineScope {
                stored.map { device -> async { device to api.me(device.token) } }.awaitAll()
            }
            val available = checks.mapNotNull { (device, result) ->
                val remote = (result as? ApiResult.Ok)?.value
                remote?.takeIf { it.id == device.id }?.let {
                    remember(it)
                    device.copy(name = it.name)
                }
            }
            val invalid = checks.filter { it.second.accountUnavailable }.map { it.first.id }.toSet()
            cache.removeDeviceAccounts(invalid)
            val selected = available.firstOrNull { it.id == preferred } ?: available.firstOrNull()
            _state.update {
                it.copy(
                    deviceAccounts = available,
                    selectedId = selected?.id,
                    checkingAccounts = false,
                    accountCheckFailed = available.size + invalid.size < stored.size,
                )
            }
        }
    }

    fun start() {
        val s = _state.value
        if (s.busy || s.checkingAccounts) return
        val a = s.deviceAccounts.firstOrNull { it.id == s.selectedId } ?: return
        _state.update { it.copy(busy = true, message = null, accountNotice = null) }
        viewModelScope.launch {
            if (load(a, allowCached = false)) {
                cache.currentAccountId = a.id
                push(Screen.M04_HOME)
            }
            _state.update { it.copy(busy = false) }
        }
    }

    fun openSignup() {
        val s = _state.value
        if (s.busy || s.checkingAccounts) return
        _state.update { it.copy(signupName = "") }
        push(Screen.M01_SIGNUP)
    }

    fun setSignupName(v: String) = _state.update { it.copy(signupName = v.take(20), message = null) }

    fun signup() {
        val s = _state.value
        val name = s.signupName.trim()
        if (name.isEmpty() || s.busy) return
        _state.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            when (val r = api.createAccount(name)) {
                is ApiResult.Ok -> {
                    val (token, acc) = r.value
                    val device = DeviceAccount(acc.id, acc.name, token)
                    cache.addDeviceAccount(device)
                    cache.currentAccountId = acc.id
                    remember(acc)
                    _state.update {
                        it.copy(deviceAccounts = it.deviceAccounts + device, selectedId = acc.id, account = acc, online = true,
                            stack = listOf(Screen.M00_START, Screen.M04_HOME), confirmedVehicleNotice = false, accountNotice = null)
                    }
                }
                is ApiResult.Rejected -> _state.update {
                    it.copy(message = when (r.status) {
                        429 -> "가입 요청이 너무 많아요. 잠시 후 다시 시도해 주세요."
                        503 -> "지금은 새 계정을 만들 수 없어요."
                        else -> "이름을 확인해 주세요(20자 이내, 특수 문자 제외)."
                    })
                }
                is ApiResult.Offline -> _state.update { it.copy(message = "인터넷 연결을 확인해 주세요.") }
            }
            _state.update { it.copy(busy = false) }
        }
    }

    fun switchAccount() {
        if (!_state.value.busy) showAccountList()
    }

    private fun showAccountList(message: String? = null, notice: String? = null) {
        accountRefresh?.cancel()
        _state.update {
            UiState(
                selectedId = it.selectedId, message = message, accountNotice = notice,
                now = clock.timeOfDay(), fixedTime = clock.fixed,
            )
        }
        checkAccounts()
    }

    fun askDeleteAccount() {
        val s = _state.value
        if (s.busy || s.checkingAccounts || s.screen != Screen.M00_START) return
        val target = s.deviceAccounts.firstOrNull { it.id == s.selectedId } ?: return
        _state.update { it.copy(deleteTarget = target, dialog = Dialog.DELETE_ACCOUNT, message = null, accountNotice = null) }
    }

    fun deleteAccount() {
        val s = _state.value
        if (s.busy || s.dialog != Dialog.DELETE_ACCOUNT) return
        val target = s.deleteTarget ?: return
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            val result = api.deleteAccount(target.token)
            if (result is ApiResult.Ok || result.accountUnavailable) {
                cache.removeDeviceAccounts(setOf(target.id))
                showAccountList(notice = "계정을 삭제했어요.")
            } else {
                showAccountList(message = "계정 삭제 결과를 확인하지 못했어요. 서버 연결을 확인한 뒤 다시 시도해 주세요.")
            }
        }
    }

    private val ApiResult<*>.accountUnavailable: Boolean
        get() = this is ApiResult.Rejected && status == 401 && error == "unauthorized"

    /** 이미 사용 중인 계정만 연결이 끊겼을 때 마지막 저장값을 볼 수 있다. */
    private suspend fun load(a: DeviceAccount, allowCached: Boolean): Boolean {
        val result = api.me(a.token)
        if (result is ApiResult.Ok && result.value.id == a.id) {
            remember(result.value)
            _state.update { it.copy(account = result.value, online = true, lastSyncAt = System.currentTimeMillis(), now = clock.timeOfDay()) }
            return true
        }
        if (result.accountUnavailable) {
            cache.removeDeviceAccounts(setOf(a.id))
            showAccountList(message = "${a.name} 계정을 더 이상 사용할 수 없어요.")
            return false
        }
        val cached = if (allowCached) cache.cachedAccounts("acct:${a.id}") else null
        val offlineAccount = cached?.first?.firstOrNull()
        if (cached != null && offlineAccount != null) {
            _state.update { it.copy(account = offlineAccount, online = false, lastSyncAt = cached.second, now = clock.timeOfDay()) }
            return true
        }
        showAccountList(message = "계정을 확인하지 못했어요. 서버 연결을 확인해 주세요.")
        return false
    }

    private fun remember(acc: RemoteAccount) = cache.saveAccounts("acct:${acc.id}", listOf(acc), System.currentTimeMillis())

    fun refresh() {
        val s = _state.value
        if (s.screen == Screen.M00_START) {
            checkAccounts()
            return
        }
        if (s.busy || accountRefresh?.isActive == true) return
        val a = s.deviceAccounts.firstOrNull { it.id == s.account?.id } ?: return
        accountRefresh = viewModelScope.launch { load(a, allowCached = true) }
    }

    // ---------- M02 운전 조건 ----------

    fun openTimeSetting() {
        val q = _state.value.account?.quietHours
        _state.update { it.copy(draftStart = q?.start ?: TimeOfDay.of(18), draftEnd = q?.end ?: TimeOfDay.of(6), draftQuietOn = true) }
        push(Screen.M02_TIME)
    }

    fun openRoadSetting() {
        _state.update { it.copy(draftAvoidHighway = it.account?.avoidHighway == true) }
        push(Screen.M02_ROAD)
    }

    fun pickStart(t: TimeOfDay) = _state.update { it.copy(draftStart = t, dialog = Dialog.NONE) }

    fun pickEnd(t: TimeOfDay) = _state.update { it.copy(draftEnd = t, dialog = Dialog.NONE) }

    fun setDraftQuietOn(on: Boolean) = _state.update { it.copy(draftQuietOn = on) }

    fun setDraftAvoidHighway(on: Boolean) = _state.update { it.copy(draftAvoidHighway = on) }

    fun saveTime() {
        val s = _state.value
        if (s.draftQuietOn && s.draftStart == s.draftEnd) return
        val acc = s.account ?: return
        save(if (s.draftQuietOn) QuietHours(s.draftStart, s.draftEnd) else null, acc.avoidHighway)
    }

    fun saveRoad() {
        val acc = _state.value.account ?: return
        save(acc.quietHours, _state.value.draftAvoidHighway)
    }

    /**
     * 서버에 저장하고 성공하면 차량에도 반영된다(M02-04). 다른 기기에서 먼저 바꿨으면(409) 최신 값을 불러와 알린다.
     * 저장에 실패하면 고친 값은 그대로 두고 팝업으로 다시 저장하게 한다.
     */
    private fun save(quiet: QuietHours?, avoidHighway: Boolean) {
        val acc = _state.value.account ?: return
        val t = token ?: return
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            when (val r = api.updateConditions(t, quiet, avoidHighway, acc.version)) {
                is ApiResult.Ok -> {
                    remember(r.value)
                    _state.update { it.copy(account = r.value, online = true, dialog = Dialog.NONE) }
                    back()
                }
                is ApiResult.Rejected -> if (r.error == "version_conflict") {
                    val cur = SyncApi.account(r.body.getJSONObject("current"))
                    remember(cur)
                    _state.update {
                        it.copy(
                            account = cur, dialog = Dialog.SAVE_CONFLICT,
                            draftStart = cur.quietHours?.start ?: it.draftStart, draftEnd = cur.quietHours?.end ?: it.draftEnd,
                            draftQuietOn = cur.quietHours != null, draftAvoidHighway = cur.avoidHighway,
                        )
                    }
                } else {
                    _state.update { it.copy(dialog = Dialog.SAVE_FAILED) }
                }
                is ApiResult.Offline -> _state.update { it.copy(dialog = Dialog.SAVE_FAILED, online = false) }
            }
            _state.update { it.copy(busy = false) }
        }
    }

    fun retrySave() {
        _state.update { it.copy(dialog = Dialog.NONE) }
        when (_state.value.screen) {
            Screen.M02_TIME -> saveTime()
            Screen.M02_ROAD -> saveRoad()
            else -> Unit
        }
    }

    // ---------- M03 차량 연결 ----------

    fun openVehicles() {
        _state.update { it.copy(pairingInput = "", pairingMessage = null, pairingOk = false) }
        push(Screen.M03_VEHICLE)
        loadVehicles()
    }

    private fun loadVehicles() {
        val t = token ?: return
        viewModelScope.launch {
            when (val r = api.myVehicles(t)) {
                is ApiResult.Ok -> _state.update { it.copy(vehicles = r.value, online = true) }
                else -> _state.update { it.copy(online = r !is ApiResult.Offline && it.online) }
            }
        }
    }

    fun setPairingInput(v: String) = _state.update { it.copy(pairingInput = v.filter(Char::isDigit).take(6), pairingMessage = null) }

    fun claimPairing() {
        val code = _state.value.pairingInput
        val t = token ?: return
        if (code.length != 6) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            val (msg, ok) = when (val r = api.claimPairing(t, code)) {
                is ApiResult.Ok -> "'${r.value.name}'과 연결됐어요. 이제 차에서 이 계정을 고를 수 있어요." to true
                is ApiResult.Rejected -> when (r.status) {
                    404 -> "번호가 맞지 않아요. 차량 화면의 번호를 다시 확인해 주세요."
                    410 -> "번호가 만료됐어요. 차량에서 [새 번호 받기]를 누른 뒤 다시 입력해 주세요."
                    429 -> "여러 번 틀렸어요. 10분 뒤에 다시 시도해 주세요."
                    else -> "연결하지 못했어요. 다시 시도해 주세요."
                } to false
                is ApiResult.Offline -> "인터넷 연결을 확인해 주세요." to false
            }
            _state.update { it.copy(busy = false, pairingMessage = msg, pairingOk = ok, pairingInput = if (ok) "" else it.pairingInput) }
            if (ok) loadVehicles()
        }
    }

    fun askUnlink(v: VehicleView) = _state.update { it.copy(unlinkTarget = v, dialog = Dialog.UNLINK_CONFIRM) }

    /** 연결 해제: 그 차량에서는 이 계정의 조건·기록을 더 볼 수 없다(E01-03). */
    fun unlink() {
        val v = _state.value.unlinkTarget ?: return
        val t = token ?: return
        viewModelScope.launch {
            val r = api.unlinkVehicle(t, v.id)
            _state.update {
                it.copy(dialog = Dialog.NONE, unlinkTarget = null,
                    pairingMessage = if (r is ApiResult.Ok) "'${v.name}' 연결을 해제했어요." else "연결을 해제하지 못했어요. 다시 시도해 주세요.",
                    pairingOk = r is ApiResult.Ok)
            }
            loadVehicles()
        }
    }

    // ---------- M07 주행 계획 ----------

    fun openPlan() {
        cancelPlanLookup()
        val now = clock.timeOfDay()
        // 처음에는 지금(시연 시각)에서 가까운 15분 단위로 맞춘다.
        val start = TimeOfDay(((now.minutes + 14) / 15 * 15) % (24 * 60))
        _state.update {
            it.copy(
                planOrigin = null, planDestination = null,
                planTime = start, planDayOffset = 0, planRoutes = emptyList(),
                planMessage = null, planSaveError = null, planEditing = null, planQuery = "", planCandidates = emptyList(),
                locatingPlanField = null, planLocationError = null,
            )
        }
        push(Screen.M07_PLAN)
    }

    private fun cancelPlanLookup() {
        val lookup = planLookup ?: return
        planLookup = null
        if (lookup.isActive) {
            lookup.cancel()
            _state.update { it.copy(busy = false, locatingPlanField = null) }
        }
    }

    fun setPlanDay(offset: Int) = _state.update { it.copy(planDayOffset = offset, planMessage = null) }

    fun pickDepart(t: TimeOfDay) = _state.update { it.copy(planTime = t, dialog = Dialog.NONE, planMessage = null) }

    fun editPlanField(f: PlanField) = _state.update { it.copy(planEditing = f, planQuery = "", planCandidates = emptyList(), planMessage = null) }

    fun setPlanQuery(q: String) = _state.update { it.copy(planQuery = q.take(80)) }

    fun searchAddress(query: String = _state.value.planQuery) {
        val t = token ?: return
        if (query.isBlank() || _state.value.busy) return
        _state.update { it.copy(busy = true, planMessage = null) }
        planLookup = viewModelScope.launch {
            when (val r = api.geocode(t, query.trim())) {
                is ApiResult.Ok -> _state.update {
                    it.copy(planCandidates = r.value, planMessage = if (r.value.isEmpty()) "찾지 못했어요. 장소 이름이나 도로명 주소로 다시 입력해 주세요." else null)
                }
                is ApiResult.Rejected -> _state.update { it.copy(planMessage = planError(r)) }
                is ApiResult.Offline -> _state.update { it.copy(planMessage = "인터넷 연결을 확인해 주세요.") }
            }
            _state.update { it.copy(busy = false) }
        }
    }

    fun chooseAddress(p: Place) {
        val s = _state.value
        if (s.busy) return
        val field = s.planEditing ?: return
        setPlanAddress(field, p)
    }

    private fun setPlanAddress(field: PlanField, place: Place) {
        _state.update {
            when (field) {
                PlanField.ORIGIN -> it.copy(planOrigin = place)
                PlanField.DESTINATION -> it.copy(planDestination = place)
            }.copy(
                planEditing = null, planCandidates = emptyList(), planRoutes = emptyList(),
                planMessage = null,
                planLocationError = it.planLocationError?.takeUnless { error -> error.first == field },
            )
        }
    }

    fun planLocationPermissionDenied(field: PlanField) {
        showPlanLocationError(field, "현재 위치를 쓰려면 앱 설정에서 위치 권한을 허용해 주세요.")
    }

    private fun showPlanLocationError(field: PlanField, message: String) {
        _state.update {
            if (it.screen == Screen.M07_PLAN) it.copy(planLocationError = field to message) else it
        }
    }

    fun useCurrentLocation(field: PlanField) {
        val s = _state.value
        if (s.screen != Screen.M07_PLAN || s.busy) return
        val context = getApplication<Application>()
        if (!CurrentLocation.hasPermission(context)) return planLocationPermissionDenied(field)
        val manager = context.getSystemService(LocationManager::class.java)
        if (manager == null || !LocationManagerCompat.isLocationEnabled(manager)) {
            showPlanLocationError(field, "휴대전화의 위치 설정을 켠 뒤 다시 눌러 주세요.")
            return
        }
        _state.update { it.copy(busy = true, locatingPlanField = field, planLocationError = null, planMessage = null) }
        planLookup = viewModelScope.launch {
            try {
                val location = CurrentLocation.get(context, manager)
                if (location != null) {
                    val deviceAddress = CurrentLocation.roadAddress(context, location)
                    val address = if (deviceAddress?.hasBuildingNumber == true) deviceAddress else {
                        val naverAddress = token?.let { t ->
                            (api.reverseGeocode(t, location.latitude, location.longitude) as? ApiResult.Ok)?.value
                        }
                        naverAddress?.takeIf { it.isNotBlank() && it.length <= 60 }
                            ?.let { CurrentLocation.RoadAddress(it, hasBuildingNumber = true) } ?: deviceAddress
                    }
                    setPlanAddress(field, Place(address?.label ?: "도로명 주소 미확인", location.latitude, location.longitude))
                    when {
                        address != null && !address.hasBuildingNumber ->
                            showPlanLocationError(field, "도로명만 확인했어요. 길찾기에는 기기의 현재 위치를 사용해요.")
                        address == null && !CurrentLocation.hasPrecisePermission(context) ->
                            showPlanLocationError(field, "도로명 주소를 찾지 못했어요. 앱의 위치 권한에서 정확한 위치를 켠 뒤 다시 시도해 주세요.")
                        address == null ->
                            showPlanLocationError(field, "도로명 주소를 찾지 못했어요. 지금 위치로 길을 찾거나 주소를 직접 입력할 수 있어요.")
                    }
                } else {
                    showPlanLocationError(field, "현재 위치를 확인하지 못했어요. 잠시 후 다시 누르거나 주소를 입력해 주세요.")
                }
            } catch (_: SecurityException) {
                planLocationPermissionDenied(field)
            } catch (_: IllegalArgumentException) {
                showPlanLocationError(field, "위치 설정을 확인한 뒤 다시 눌러 주세요.")
            }
            _state.update { it.copy(busy = false, locatingPlanField = null) }
        }
    }

    /** 시연 주소 버튼: 좌표가 있으면 바로 쓰고, 없으면 주소 검색 후 첫 결과를 쓴다. */
    fun useDemoPlace(d: DemoPlace) {
        if (_state.value.busy) return
        d.place?.let { return chooseAddress(it) }
        if (d.showList) {
            _state.update { it.copy(planQuery = d.query!!) }
            return searchAddress(d.query!!)
        }
        val t = token ?: return
        _state.update { it.copy(busy = true) }
        planLookup = viewModelScope.launch {
            val r = api.geocode(t, d.query!!)
            _state.update { it.copy(busy = false) }
            if (r is ApiResult.Ok && r.value.isNotEmpty()) chooseAddress(r.value.first())
            else _state.update { it.copy(planMessage = if (r is ApiResult.Rejected) planError(r) else "주소를 찾지 못했어요.") }
        }
    }

    fun findRoutes() {
        val s = _state.value
        if (s.busy) return
        if (s.planInPast) return _state.update { it.copy(planMessage = PAST_MESSAGE) }
        val t = token ?: return
        val o = s.planOrigin ?: return
        val d = s.planDestination ?: return
        _state.update { it.copy(busy = true, planMessage = null, planRoutes = emptyList()) }
        planLookup = viewModelScope.launch {
            when (val r = api.routes(t, o, d)) {
                is ApiResult.Ok -> _state.update {
                    it.copy(
                        planRoutes = r.value,
                        planMessage = if (r.value.isEmpty()) "경로를 찾지 못했어요. 출발지·목적지를 확인해 주세요." else null,
                    )
                }
                is ApiResult.Rejected -> _state.update { it.copy(planMessage = planError(r)) }
                is ApiResult.Offline -> _state.update { it.copy(planMessage = "인터넷 연결을 확인해 주세요.") }
            }
            _state.update { it.copy(busy = false) }
        }
    }

    internal suspend fun loadStaticRouteMap(latCell: Int, lonCell: Int, zoom: Int, width: Int): Bitmap? {
        val t = token ?: return null
        val image = (api.staticRouteMap(t, latCell, lonCell, zoom, width) as? ApiResult.Ok)?.value ?: return null
        return withContext(Dispatchers.IO) {
            try {
                val bytes = Base64.decode(image, Base64.NO_WRAP)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }

    /** "이 경로대로 주행 계획하기": 서버에 저장하면 연결된 차량에서 바로 내비에 적용할 수 있다. */
    fun savePlan(option: String) {
        val s = _state.value
        if (s.busy || !s.online || s.screen != Screen.M07_PLAN || s.dialog != Dialog.NONE) return
        if (s.planInPast) return _state.update { it.copy(dialog = Dialog.PLAN_SAVE, planSaveError = PAST_MESSAGE) }
        val t = token ?: return _state.update {
            it.copy(dialog = Dialog.PLAN_SAVE, planSaveError = "계정을 다시 확인한 뒤 저장해 주세요.")
        }
        val origin = s.planOrigin ?: return
        val destination = s.planDestination ?: return
        val route = s.planRoutes.firstOrNull { it.option == option } ?: return
        _state.update { it.copy(busy = true, dialog = Dialog.PLAN_SAVE, planMessage = null, planSaveError = null) }
        viewModelScope.launch {
            when (val r = api.savePlan(t, origin, destination, s.planDepartAt, route)) {
                is ApiResult.Ok -> {
                    val acc = _state.value.account?.copy(plan = r.value)
                    acc?.let(::remember)
                    _state.update { it.copy(account = acc, busy = false) }
                }
                is ApiResult.Rejected -> _state.update {
                    val error = when {
                        r.body.optString("field") == "departAt" -> PAST_MESSAGE
                        r.status == 401 -> "계정을 다시 확인한 뒤 저장해 주세요."
                        else -> planError(r)
                    }
                    it.copy(busy = false, planSaveError = error)
                }
                is ApiResult.Offline -> _state.update {
                    it.copy(busy = false, planSaveError = "서버에 연결하지 못했어요. 연결을 확인한 뒤 다시 눌러 주세요.")
                }
            }
        }
    }

    fun clearPlan() {
        val t = token ?: return
        viewModelScope.launch {
            if (api.deletePlan(t) is ApiResult.Ok) {
                val acc = _state.value.account?.copy(plan = null)
                acc?.let(::remember)
                _state.update { it.copy(account = acc) }
            }
        }
    }

    private companion object {
        const val PAST_MESSAGE = "이미 지난 시각이에요. '내일'을 고르거나 출발 시각을 바꿔 주세요."
    }

    private fun planError(r: ApiResult.Rejected) = when (r.status) {
        429 -> "검색을 너무 많이 했어요. 10분 뒤에 다시 시도해 주세요."
        503 -> "지금은 길찾기를 쓸 수 없어요."
        502 -> "길찾기 서비스가 응답하지 않아요. 잠시 후 다시 시도해 주세요."
        else -> "요청을 처리하지 못했어요. 입력을 확인해 주세요."
    }

    // ---------- T01~T03, M05 모의 할인권 ----------

    fun openCoupon() {
        _state.update { it.copy(now = clock.timeOfDay()) }
        push(Screen.T01_COUPON)
        if (_state.value.couponsLeft == 0) showDialog(Dialog.COUPON_EMPTY)
        refresh()
    }

    fun confirmVehicleNotice(on: Boolean) = _state.update { it.copy(confirmedVehicleNotice = on) }

    fun chooseCoupon() {
        val s = _state.value
        if (s.couponsLeft == 0) return showDialog(Dialog.COUPON_EMPTY)
        if (!s.canUseCoupon) return
        _state.update { it.copy(pendingRequestId = UUID.randomUUID().toString()) }
        push(Screen.T02_USE)
    }

    /** '이용 완료 입력': 서버가 월 한도와 중복을 확인하고 차감한다(T02-03). 같은 requestId로 다시 보내도 한 번만 차감된다. */
    fun completeUse() {
        val req = _state.value.pendingRequestId ?: return
        val t = token ?: return
        viewModelScope.launch {
            _state.update { it.copy(busy = true) }
            when (val r = api.redeem(t, req)) {
                is ApiResult.Ok -> {
                    val use = r.value.uses.firstOrNull { it.requestId == req }
                    val acc = _state.value.account?.copy(coupons = r.value)
                    acc?.let(::remember)
                    _state.update {
                        it.copy(
                            account = acc, lastUse = use, pendingRequestId = null, dialog = Dialog.NONE, online = true,
                            stack = it.stack.dropLast(1).dropLastWhile { s -> s == Screen.T01_COUPON } + Screen.T03_DONE,
                        )
                    }
                }
                is ApiResult.Rejected -> if (r.error == "limit_reached") showDialog(Dialog.COUPON_EMPTY) else showDialog(Dialog.REDEEM_FAILED)
                is ApiResult.Offline -> _state.update { it.copy(dialog = Dialog.REDEEM_FAILED) }
            }
            _state.update { it.copy(busy = false) }
        }
    }

    /** 실패 팝업 '다시 확인': 같은 사용 건 ID로 다시 보낸다. 서버가 이미 처리했으면 그 결과를 돌려준다. */
    fun recheckUse() {
        showDialog(Dialog.NONE)
        completeUse()
    }

    fun openHistory() {
        push(Screen.M05_HISTORY)
        refresh()
    }

    // ---------- 시연 도구 ----------

    fun setFixedTime(t: TimeOfDay?) {
        clock.fixed = t
        _state.update { it.copy(fixedTime = t, now = clock.timeOfDay()) }
    }

    fun failNextRequest() {
        api.failNextWrite = true
        _state.update { it.copy(dialog = Dialog.NONE) }
    }

    /** 이 기기에 저장한 계정 목록만 지운다(서버 계정은 남는다). */
    fun resetDevice() {
        if (_state.value.busy) return
        accountRefresh?.cancel()
        cache.clear()
        clock.fixed = TimeOfDay.of(18, 30)
        _state.update { UiState() }
    }
}
