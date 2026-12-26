package com.campuseats.ui.pantry

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.campuseats.core.Money
import com.campuseats.storage.PantryRepository
import com.campuseats.storage.Purchase
import com.campuseats.storage.DirectPurchaseLine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PurchaseSection(repo: PantryRepository, history: Boolean, message: (String) -> Unit) {
    val orders by remember(repo) { repo.observePurchases() }.collectAsState(emptyList())
    var editing by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Purchase?>(null) }
    var receiving by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    fun open(order: Purchase?, receipt: Boolean) {
        selected = order
        receiving = receipt
        editing = true
        error = null
    }
    fun commit(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                action()
                editing = false
                message("已保存")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "保存失败"
                if (!editing) message(error.orEmpty())
            } finally {
                busy = false
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!history) Button(onClick = { open(null, false) }) { Text("记采购") }
        orders.filter { it.pending != history }.forEach { order ->
            Text(order.source.ifBlank { "自主采购" })
            Text(order.lines.joinToString("、") { "${it.name} · 已收 ${it.received}/${it.quantity}" })
            FlowRow {
                if (order.pending) TextButton(onClick = { open(order, true) }) { Text("收货入库") }
                TextButton(onClick = { open(order, false) }) { Text("再买一份") }
                if (order.receipts.isNotEmpty()) TextButton(
                    onClick = { commit { repo.undoReceipt(order) } }, enabled = !busy,
                ) { Text("撤销上次入库") }
            }
        }
    }
    if (!editing) return
    val order = selected
    var source by remember { mutableStateOf(order?.source.orEmpty()) }
    var amount by remember { mutableStateOf("") }
    val names = remember { mutableStateListOf<String>().apply { addAll(order?.lines?.map { it.name } ?: listOf("")) } }
    val counts = remember { mutableStateListOf<String>().apply {
        addAll(order?.lines?.map { (if (receiving) it.quantity - it.received else it.quantity).toString() } ?: listOf("1"))
    } }
    fun save(stockNow: Boolean) = commit {
        val quantities = counts.map { requireNotNull(it.toIntOrNull()) { "请填写整数数量" } }
        if (receiving) {
            repo.receive(requireNotNull(order), quantities)
        } else {
            val paid = if (amount.isBlank()) null else requireNotNull(Money.parseYuanToCents(amount)) { "请核对实付金额" }
            require(names.all { it.isNotBlank() } && quantities.all { it > 0 }) { "请填写品名和购买数量" }
            repo.buy(source, names.mapIndexed { i, name -> DirectPurchaseLine(name.trim(), quantities[i]) }, paid, stockNow)
        }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) editing = false },
        title = { Text(if (receiving) "确认本次实收" else "记采购") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!receiving) OutlinedTextField(source, { source = it }, label = { Text("购买来源（选填）") })
                names.indices.forEach { i ->
                    if (receiving) Text(names[i]) else OutlinedTextField(names[i], { names[i] = it }, label = { Text("品名") })
                    OutlinedTextField(counts[i], { counts[i] = it }, label = { Text(if (receiving) "实收数量，未到填 0" else "购买数量") })
                }
                if (!receiving) {
                    TextButton(onClick = { names.add(""); counts.add("1") }) { Text("添加一项") }
                    OutlinedTextField(amount, { amount = it }, label = { Text("整单实付（元，选填）") })
                }
                error?.let { Text(it) }
            }
        },
        confirmButton = {
            Row {
                if (!receiving) TextButton(onClick = { save(false) }, enabled = !busy) { Text("记在途") }
                Button(onClick = { save(true) }, enabled = !busy) { Text("确认入库") }
            }
        },
        dismissButton = { TextButton(onClick = { editing = false }, enabled = !busy) { Text("取消") } },
    )
}
