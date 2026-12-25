package com.netprotect.app.impact

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.netprotect.app.account.AccountViewModel

@Composable
fun ImpactScreen(onLeave: () -> Unit, modifier: Modifier = Modifier, account: AccountViewModel = viewModel()) {
    Impact(account.phones.size, onLeave, modifier)
}

private fun money(value: Double) = "$%.2f".format(value)

/** [phones] is how many old phones the household uses now. */
@Composable
fun Impact(phones: Int, onLeave: () -> Unit, modifier: Modifier = Modifier) {
    val start = Assumptions()
    var grams by rememberSaveable { mutableStateOf("") }
    var camera by rememberSaveable { mutableStateOf(start.cameraPrice.toString()) }
    var accessories by rememberSaveable { mutableStateOf(start.accessoriesPerPhone.toString()) }
    var watts by rememberSaveable { mutableStateOf(start.wattsPerDevice.toString()) }
    var cents by rememberSaveable { mutableStateOf(start.centsPerKwh.toString()) }
    var cloud by rememberSaveable { mutableStateOf(start.cloudPerMonth.toString()) }
    var months by rememberSaveable { mutableStateOf(start.months.toString()) }

    fun number(text: String) = text.toDoubleOrNull()?.takeIf { it >= 0 && it < 1_000_000 }
    val values = listOf(camera, accessories, watts, cents, cloud, months).map(::number)

    @Composable
    fun field(label: String, value: String, change: (String) -> Unit) = OutlinedTextField(
        value, change, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
    )

    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Impact", style = MaterialTheme.typography.headlineMedium)
        Text("Devices kept in use: $phones", style = MaterialTheme.typography.titleLarge)
        Text("This doesn't prove that any waste was prevented.")
        field("Their total weight in grams, if you weighed them", grams) { grams = it }
        number(grams)?.takeIf { it > 0 }?.let { Text("Weight kept in use: %.2f kg".format(it / 1000)) }

        if (values.any { it == null }) {
            Text("Fill in every number below to see the comparison.", color = MaterialTheme.colorScheme.error)
        } else {
            val (price, extra, power, rate, service) = values.take(5).map { it!! }
            val period = values[5]!!.toInt()
            val with = Assumptions(price, extra, power, rate, service, period)
            val result = estimate(phones, with)
            Text("Over $period months, estimated", style = MaterialTheme.typography.titleMedium)
            Text("Old phones: ${money(result.reuse)}")
            Text("$phones × (${money(extra)} mount and charger + ${money(result.electricityPerDevice)} electricity) + $period × ${money(service)} cloud")
            Text("New basic cameras: ${money(result.buying)}")
            Text("$phones × (${money(price)} camera + ${money(result.electricityPerDevice)} electricity)")
            Text("Electricity for one device: $power W × $period × 730 hours × $rate cents per kWh")
        }

        Text("Numbers used", style = MaterialTheme.typography.titleMedium)
        field("Price of one basic camera (US $)", camera) { camera = it }
        field("Mount and charger for one phone (US $)", accessories) { accessories = it }
        field("Power one device draws (watts)", watts) { watts = it }
        field("Electricity (US cents per kWh)", cents) { cents = it }
        field("Cloud services a month (US $)", cloud) { cloud = it }
        field("Months", months) { months = it }
        SOURCES.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
        Button(onLeave) { Text("Back") }
    }
}
