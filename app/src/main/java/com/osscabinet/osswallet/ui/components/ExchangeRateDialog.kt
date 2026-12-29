package com.osscabinet.ossWallet.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import com.osscabinet.ossWallet.ui.theme.AeonTheme
import com.osscabinet.ossWallet.ui.theme.AppColors
import com.osscabinet.ossWallet.ui.theme.AppTextStyles
import com.osscabinet.ossWallet.ui.theme.OssWalletTheme
import java.math.BigDecimal
import java.math.RoundingMode

private const val RATE_DISPLAY_SCALE = 8

/**
 * Dialog for entering an exchange rate between two currencies, in either direction.
 *
 * [initialRate] and the value passed to [onConfirm] are always source→target (the field
 * everywhere else in the app treats [initialRate] as; see TransactionEntryService). The user
 * can instead type the rate as target→source (e.g. they know "1 EUR = 1.18 USD" rather than
 * "1 USD = 0.85 EUR"); the dialog converts it back to source→target before calling [onConfirm].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExchangeRateDialog(
    initialRate: BigDecimal?,
    sourceCurrency: String = "",
    targetCurrency: String = "",
    onDismiss: () -> Unit,
    onConfirm: (BigDecimal) -> Unit
) {
    // true = typing target→source (e.g. "1 EUR = ? USD"); false = source→target (default).
    var isReversed by remember { mutableStateOf(false) }

    fun toDisplayValue(sourceToTarget: BigDecimal): BigDecimal =
        if (!isReversed || sourceToTarget.signum() == 0) sourceToTarget
        else BigDecimal.ONE.divide(sourceToTarget, RATE_DISPLAY_SCALE, RoundingMode.HALF_UP).stripTrailingZeros()

    var rateText by remember(initialRate) {
        mutableStateOf(toDisplayValue(initialRate ?: BigDecimal.ONE).toPlainString())
    }

    // Preserves the numeric meaning across a direction flip, instead of leaving the old text
    // in place under a now-wrong label (e.g. "0.85" relabelled from "1 USD = ? EUR" to
    // "1 EUR = ? USD" without becoming "1.18").
    fun flipDirection() {
        val current = rateText.toBigDecimalOrNull()
        isReversed = !isReversed
        if (current != null && current.signum() != 0) {
            rateText = BigDecimal.ONE.divide(current, RATE_DISPLAY_SCALE, RoundingMode.HALF_UP)
                .stripTrailingZeros().toPlainString()
        }
    }

    val fromCode = if (isReversed) targetCurrency else sourceCurrency
    val toCode = if (isReversed) sourceCurrency else targetCurrency
    val canShowDirection = sourceCurrency.isNotBlank() && targetCurrency.isNotBlank() &&
        sourceCurrency != targetCurrency

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                "Exchange Rate",
                style = AppTextStyles.cardTitle
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(AeonTheme.dimensions.spacingMd),
                horizontalAlignment = Alignment.Start,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    "Enter the exchange rate for this transfer",
                    style = AppTextStyles.caption,
                    color = AppColors.contentSecondary
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(AeonTheme.dimensions.spacingSm),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedTextField(
                        value = rateText,
                        onValueChange = { rateText = it },
                        label = {
                            Text(
                                if (canShowDirection) "1 $fromCode = ? $toCode" else "Rate",
                                style = AppTextStyles.formFieldHint
                            )
                        },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        shape = RoundedCornerShape(AeonTheme.dimensions.componentCornerRadius),
                        textStyle = AppTextStyles.formFieldValue
                    )

                    if (canShowDirection) {
                        IconButton(onClick = ::flipDirection) {
                            Icon(
                                Icons.Rounded.SwapVert,
                                contentDescription = "Swap rate direction",
                                tint = AppColors.primary
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    rateText.toBigDecimalOrNull()?.takeIf { it.signum() != 0 }?.let { typed ->
                        val sourceToTarget = if (!isReversed) typed else {
                            BigDecimal.ONE.divide(typed, RATE_DISPLAY_SCALE, RoundingMode.HALF_UP).stripTrailingZeros()
                        }
                        onConfirm(sourceToTarget)
                    }
                },
                shape = RoundedCornerShape(AeonTheme.dimensions.buttonCornerRadius),
                enabled = rateText.toBigDecimalOrNull()?.let { it.signum() != 0 } ?: false,
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                    containerColor = AppColors.primary,
                    contentColor = AppColors.onPrimary
                )
            ) {
                Icon(
                    Icons.Rounded.Check,
                    contentDescription = null,
                    modifier = Modifier.size(AeonTheme.dimensions.iconSizeSm)
                )
                Spacer(modifier = Modifier.width(AeonTheme.dimensions.spacingSm))
                Text("Confirm", style = AppTextStyles.buttonLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", style = AppTextStyles.buttonLabel, color = AppColors.primary)
            }
        },
        shape = RoundedCornerShape(AeonTheme.dimensions.dialogCornerRadius),
        containerColor = AppColors.panelSurface
    )
}

@androidx.compose.ui.tooling.preview.Preview(showBackground = true)
@Composable
fun ExchangeRateDialogPreview() {
    OssWalletTheme {
        ExchangeRateDialog(
            initialRate = BigDecimal("1.25"),
            sourceCurrency = "USD",
            targetCurrency = "EUR",
            onDismiss = {},
            onConfirm = {}
        )
    }
}
