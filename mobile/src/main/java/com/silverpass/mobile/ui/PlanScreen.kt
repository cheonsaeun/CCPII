package com.silverpass.mobile.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.silverpass.core.sync.RouteOptionView
import com.silverpass.core.ui.BigButton
import com.silverpass.core.ui.Body
import com.silverpass.core.ui.InfoBox
import com.silverpass.core.ui.SourceTag
import com.silverpass.core.ui.Sp
import com.silverpass.core.ui.Title
import com.silverpass.mobile.CurrentLocation
import com.silverpass.mobile.DemoPlace
import com.silverpass.mobile.Dialog
import com.silverpass.mobile.MobileViewModel
import com.silverpass.mobile.PlanField
import com.silverpass.mobile.UiState
import kotlin.math.cos
import kotlinx.coroutines.launch

// ---------- M07 주행 계획 ----------

@Composable
fun PlanScreen(s: UiState, vm: MobileViewModel) {
    val context = LocalContext.current
    var pendingLocationField by rememberSaveable { mutableStateOf<PlanField?>(null) }
    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val field = pendingLocationField
        pendingLocationField = null
        if (field != null) {
            if (CurrentLocation.hasPermission(context)) vm.useCurrentLocation(field)
            else vm.planLocationPermissionDenied(field)
        }
    }
    fun requestLocation(field: PlanField) {
        if (CurrentLocation.hasPermission(context)) {
            vm.useCurrentLocation(field)
        } else {
            pendingLocationField = field
            locationPermission.launch(CurrentLocation.permissions)
        }
    }

    Text("주행 계획", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Sp.Sub)
    Spacer(Modifier.height(18.dp))
    Title("언제 어디로\n가실 건가요?")
    Spacer(Modifier.height(8.dp))
    Body("출발 전에 운전 조건과 맞는 길을 미리 찾아 드려요.")
    Spacer(Modifier.height(18.dp))

    // 출발 일시 (M07-01)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("오늘" to 0, "내일" to 1).forEach { (label, off) -> DayChip(label, s.planDayOffset == off) { vm.setPlanDay(off) } }
    }
    Spacer(Modifier.height(10.dp))
    InfoBox(
        "출발 시각 · ${if (s.planDayOffset == 0) "오늘" else "내일"}", s.planTime.label(), Modifier.fillMaxWidth(),
        valueColor = if (s.planInPast) Sp.Warn else Sp.Ink, onClick = { vm.showDialog(Dialog.PICK_DEPART) },
    )
    if (s.planInPast) Body("이미 지난 시각이에요. '내일'을 고르거나 출발 시각을 바꿔 주세요.", color = Sp.Warn, size = 16)
    Spacer(Modifier.height(10.dp))
    InfoBox("출발지", s.planOrigin?.label ?: "눌러서 주소 입력", Modifier.fillMaxWidth(), onClick = { vm.editPlanField(PlanField.ORIGIN) })
    LocationButton(s, PlanField.ORIGIN, "현재 위치를 출발지로") { requestLocation(PlanField.ORIGIN) }
    if (s.planEditing == PlanField.ORIGIN) AddressInput(s, vm, listOf(DemoPlace.HOME))
    Spacer(Modifier.height(10.dp))
    InfoBox("목적지", s.planDestination?.label ?: "눌러서 주소 입력", Modifier.fillMaxWidth(), onClick = { vm.editPlanField(PlanField.DESTINATION) })
    LocationButton(s, PlanField.DESTINATION, "현재 위치를 목적지로") { requestLocation(PlanField.DESTINATION) }
    if (s.planEditing == PlanField.DESTINATION) AddressInput(s, vm, listOf(DemoPlace.SOGANG, DemoPlace.MORAN))
    Spacer(Modifier.height(18.dp))
    BigButton("길 찾기", vm::findRoutes, primary = s.planRoutes.isEmpty(), enabled = s.planOrigin != null && s.planDestination != null && !s.busy && s.online && !s.planInPast)
    s.planMessage?.let {
        Spacer(Modifier.height(10.dp))
        Body(it, color = Sp.Warn, size = 17)
    }

    // 경로 옵션별 결과 (M07-02)
    if (s.planRoutes.isNotEmpty()) {
        Spacer(Modifier.height(22.dp))
        Text("경로 ${s.planRoutes.size}가지", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Sp.Ink)
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Body("예상 경로 · 네이버 길찾기", size = 14)
            Spacer(Modifier.padding(4.dp))
            SourceTag("실제 주행 경로는 차에서 다시 확인")
        }
        Spacer(Modifier.height(10.dp))
        Body("네이버지도에서 길을 다시 찾으므로 일부 구간이 달라질 수 있어요.", size = 14)
        Spacer(Modifier.height(10.dp))
        val viewports = remember(s.planRoutes) { s.planRoutes.associate { it.option to RouteCardViewport.fit(it.path) } }
        val mapImages = remember(viewports) { mutableStateMapOf<RouteCardViewport, ImageBitmap>() }
        LaunchedEffect(viewports, s.online) {
            if (!s.online) return@LaunchedEffect
            viewports.values.filterNotNull().distinct().forEach { frame ->
                launch {
                    if (frame !in mapImages) {
                        vm.loadStaticRouteMap(frame.latCell, frame.lonCell, frame.zoom, frame.width)
                            ?.asImageBitmap()?.let { mapImages[frame] = it }
                    }
                }
            }
        }
        val origin = s.planOrigin
        val destination = s.planDestination
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            s.planRoutes.forEach { r ->
                val backdrop = viewports[r.option]?.let { frame -> mapImages[frame]?.let { frame to it } }
                RouteCard(
                    s, r, backdrop,
                    onSave = { vm.savePlan(r.option) },
                    onDetails = if (origin != null && destination != null) {
                        { openNaverRoute(context, origin, destination, r.path) }
                    } else null,
                )
            }
        }
        Spacer(Modifier.height(18.dp))
        if (s.planRoutes.none { s.evaluate(it).ok }) {
            Body("모든 길이 운전 조건과 맞지 않아요. 출발 시각을 바꾸거나 택시를 이용해 보세요.", color = Sp.Warn, size = 17)
        }
    }
    Spacer(Modifier.height(10.dp))
    BigButton("홈으로", vm::home)
}

@Composable
private fun LocationButton(s: UiState, field: PlanField, label: String, onClick: () -> Unit) {
    Spacer(Modifier.height(6.dp))
    BigButton(
        if (s.locatingPlanField == field) "현재 위치를 불러오는 중…" else label,
        onClick, height = 52.dp, enabled = !s.busy,
    )
    s.planLocationError?.takeIf { it.first == field }?.let { (_, message) ->
        Spacer(Modifier.height(6.dp))
        Body(message, color = Sp.Warn, size = 16)
    }
}

@Composable
private fun AddressInput(s: UiState, vm: MobileViewModel, demos: List<DemoPlace>) {
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
        value = s.planQuery, onValueChange = vm::setPlanQuery, modifier = Modifier.fillMaxWidth(),
        textStyle = TextStyle(fontSize = 20.sp), singleLine = true,
        placeholder = { Text("장소 이름이나 도로명 주소", fontSize = 16.sp) },
    )
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BigButton("찾기", { vm.searchAddress() }, Modifier.weight(1f), height = 52.dp, enabled = s.planQuery.isNotBlank() && !s.busy)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        demos.forEach { d -> SmallText(d.label) { vm.useDemoPlace(d) } }
    }
    s.planCandidates.forEach { p ->
        Text(
            p.label,
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { vm.chooseAddress(p) }.padding(vertical = 12.dp, horizontal = 8.dp),
            fontSize = 18.sp, color = Sp.Ink,
        )
    }
}

@Composable
private fun RouteCard(
    s: UiState,
    r: RouteOptionView,
    backdrop: Pair<RouteCardViewport, ImageBitmap>?,
    onSave: () -> Unit,
    onDetails: (() -> Unit)?,
) {
    val e = s.evaluate(r)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Sp.Surface)
            .padding(16.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(r.label, fontSize = 21.sp, fontWeight = FontWeight.Bold, color = Sp.Ink, modifier = Modifier.weight(1f))
            if (onDetails != null) {
                OutlinedButton(
                    onClick = onDetails,
                    modifier = Modifier.semantics { contentDescription = "${r.label} 자세히 보기" },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text("자세히 보기", fontSize = 14.sp, color = Sp.Primary, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "약 ${duration(r.durationS)} · ${"%.0f".format(r.distanceM / 1000.0)}km · 통행료 ${"%,d".format(r.tollFare)}원",
            fontSize = 16.sp, color = Sp.Sub,
        )
        Text("도착 예정 ${if (e.arrivesNextDay) "다음 날 " else ""}${e.arrival.label()}", fontSize = 17.sp, color = Sp.Ink)
        Spacer(Modifier.height(8.dp))
        val highwayColor = if (e.highwayConflict) Sp.Warn else Color(0xFF7041A8)
        RouteMap(r, highwayColor, backdrop)
        if (r.highwayRanges.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                RoadLegend(OrdinaryRoadColor, "일반도로")
                RoadLegend(highwayColor, if (e.highwayConflict) "고속도로 · 피하기" else "고속도로")
            }
        }
        Spacer(Modifier.height(8.dp))
        Check(
            e.quiet == null,
            when {
                s.account?.quietHours == null -> "운전을 쉬는 시간: 정하지 않았어요"
                e.quiet == null -> "운전을 쉬는 시간과 겹치지 않아요"
                e.quiet.atDeparture -> "출발 시각이 운전을 쉬는 시간이에요"
                else -> "운전 중 ${e.quiet.at.label()}부터 운전을 쉬는 시간이에요"
            },
        )
        Check(
            !e.highwayConflict,
            when {
                r.highways.isEmpty() -> "고속도로 없음"
                s.account?.avoidHighway == true -> "고속도로 포함: ${r.highways.take(3).joinToString(", ")}"
                else -> "고속도로 포함(피하기로 정하지 않음): ${r.highways.take(2).joinToString(", ")}"
            },
        )
        Spacer(Modifier.height(12.dp))
        BigButton(
            "이 경로대로 주행 계획하기", onSave,
            Modifier.semantics { contentDescription = "${r.label} 이 경로대로 주행 계획하기" },
            primary = true,
            enabled = !s.busy && s.online && !s.planInPast,
        )
    }
}

@Composable
private fun Check(ok: Boolean, text: String) {
    Text((if (ok) "✓ " else "✕ ") + text, fontSize = 16.sp, color = if (ok) Sp.Ok else Sp.Warn, fontWeight = FontWeight.SemiBold)
}

private val OrdinaryRoadColor = Color(0xFF3E6FD8)

@Composable
private fun RoadLegend(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(width = 14.dp, height = 4.dp).background(color, RoundedCornerShape(2.dp)))
        Text(label, fontSize = 13.sp, color = Sp.Sub)
    }
}

/** 같은 좌표계 위에 일반도로와 고속도로 구간을 그린다. */
@Composable
private fun RouteMap(r: RouteOptionView, highwayColor: Color, backdrop: Pair<RouteCardViewport, ImageBitmap>?) {
    val pts = r.path
    Box(Modifier.fillMaxWidth().aspectRatio(3f).clip(RoundedCornerShape(12.dp)).background(Color(0xFFE9EEF3))) {
        backdrop?.let { (_, image) ->
            Image(image, "${r.label} 네이버 정적 지도", Modifier.matchParentSize(), contentScale = ContentScale.FillBounds)
        }
        Canvas(Modifier.matchParentSize()) {
            if (pts.size < 2) return@Canvas
            val frame = backdrop?.first
            val offsets = if (frame != null) {
                pts.map { (lat, lon) ->
                    val (x, y) = frame.position(lat, lon)
                    Offset(x.toFloat() * size.width, y.toFloat() * size.height)
                }
            } else {
                val k = cos(Math.toRadians(pts.map { it.first }.average()))
                val xs = pts.map { it.second * k }
                val ys = pts.map { it.first }
                val minX = xs.min()
                val maxX = xs.max()
                val minY = ys.min()
                val maxY = ys.max()
                val pad = 12.dp.toPx()
                val scale = minOf((size.width - 2 * pad) / (maxX - minX).coerceAtLeast(1e-6), (size.height - 2 * pad) / (maxY - minY).coerceAtLeast(1e-6))
                val ox = (size.width - (maxX - minX) * scale) / 2
                val oy = (size.height - (maxY - minY) * scale) / 2
                pts.indices.map { i -> Offset((ox + (xs[i] - minX) * scale).toFloat(), (oy + (maxY - ys[i]) * scale).toFloat()) }
            }
            fun line(range: IntRange) = Path().apply {
                val first = offsets[range.first]
                moveTo(first.x, first.y)
                for (i in (range.first + 1)..range.last) {
                    val point = offsets[i]
                    lineTo(point.x, point.y)
                }
            }
            val route = line(pts.indices)
            val stroke = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round)
            if (frame != null) drawPath(route, Color.White, style = Stroke(width = 8.dp.toPx(), cap = StrokeCap.Round))
            drawPath(route, OrdinaryRoadColor, style = stroke)
            r.highwayRanges.forEach { drawPath(line(it), highwayColor, style = stroke) }
            drawCircle(Sp.Ok, 7.dp.toPx(), offsets.first())
            drawCircle(Sp.Ink, 7.dp.toPx(), offsets.last())
        }
    }
}

@Composable
private fun DayChip(label: String, on: Boolean, onClick: () -> Unit) {
    Text(
        label,
        Modifier.clip(RoundedCornerShape(20.dp)).background(if (on) Sp.Primary else Sp.Box).clickable(onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 10.dp),
        color = if (on) Color.White else Sp.Ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun SmallText(text: String, onClick: () -> Unit) {
    Text(text, Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(vertical = 10.dp, horizontal = 4.dp), fontSize = 16.sp, color = Sp.Sub)
}

private fun duration(s: Int): String {
    val h = s / 3600
    val m = (s % 3600) / 60
    return if (h > 0) "${h}시간 ${m}분" else "${m}분"
}
