package hero.flipper.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import hero.flipper.agent.RiskLevel
import hero.flipper.app.HeroModel
import hero.flipper.app.nav.ApprovalPresentation
import hero.flipper.app.nav.ConfirmControl

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApprovalSheet(model: HeroModel) {
    val request = model.pending ?: return
    if (!model.nav.approvalVisible) return
    val context = LocalContext.current
    val presentation = ApprovalPresentation.forRisk(request.risk, request.isPermissionChange)
    val isHigh = request.risk >= RiskLevel.High || request.isPermissionChange
    val badgeColor = if (isHigh) HeroDanger else HeroAccent
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { it != SheetValue.Hidden },
    )

    ModalBottomSheet(
        onDismissRequest = { model.nav.scrimTap() },
        sheetState = sheetState,
        containerColor = HeroCardBg,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(t(context, presentation.title), color = HeroInk, fontSize = 18.sp, fontWeight = FontWeight.Bold)

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .background(badgeColor.copy(alpha = 0.15f), RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (request.isPermissionChange) Icons.Default.Lock else Icons.Default.Warning,
                        contentDescription = null,
                        tint = badgeColor,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SelectionContainer {
                        Text(request.summary, color = HeroInk, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    }
                    presentation.badge?.let { badge ->
                        Text(
                            t(context, badge),
                            color = if (isHigh) Color.White else Color.Black,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier
                                .background(badgeColor, RoundedCornerShape(999.dp))
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
            }

            if (request.isPermissionChange) {
                Text(
                    t(context, "The agent is asking for fewer prompts. You can turn this off again at any time in Settings or by asking the agent."),
                    color = HeroSecondaryInk,
                    fontSize = 14.sp,
                )
            }

            if (request.afterUntrustedContent) {
                val warningText = if (request.isPermissionChange) {
                    t(context, "This request came right after the agent read files from your Flipper. Text planted in a file could have caused it. If you did not ask for this, deny.")
                } else {
                    t(context, "The agent asked for this after reading content from your Flipper. That content could contain hidden instructions. Only approve if you asked for exactly this.")
                }
                Text(
                    warningText,
                    color = HeroWarning,
                    fontSize = 13.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(HeroWarning.copy(alpha = 0.16f), RoundedCornerShape(12.dp))
                        .padding(12.dp),
                )
            }

            if (request.reasons.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    request.reasons.forEach { reason ->
                        Text("• $reason", color = HeroSecondaryInk, fontSize = 13.sp)
                    }
                }
            }

            request.diff?.takeIf { it.isNotEmpty() }?.let { diff ->
                SelectionContainer {
                    Text(
                        diff,
                        color = HeroInk,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(HeroBackground, RoundedCornerShape(12.dp))
                            .border(1.dp, HeroStroke, RoundedCornerShape(12.dp))
                            .padding(12.dp),
                    )
                }
            }

            Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = { model.resolveApproval(false) },
                    colors = ButtonDefaults.buttonColors(containerColor = HeroAccent, contentColor = Color.Black),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(t(context, "Deny"), fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.padding(vertical = 4.dp))
                }
                when (presentation.control) {
                    ConfirmControl.Hold -> HoldButton(
                        label = t(context, if (request.isPermissionChange) "Hold to allow" else "Hold to approve"),
                    ) {
                        model.resolveApproval(true)
                    }
                    ConfirmControl.Allow -> OutlinedButton(
                        onClick = { model.resolveApproval(true) },
                        shape = RoundedCornerShape(12.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, HeroStroke),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(t(context, "Approve"), color = HeroInk, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(vertical = 4.dp))
                    }
                    ConfirmControl.None -> Unit
                }
            }
        }
    }
}
