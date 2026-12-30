package com.itzfallenme.katmusic.ui.screens.search

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.itzfallenme.katmusic.data.soniq.SoniqAccount
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/** Premium status and checkout. Payment opens in the browser; only the server activates Premium. */
@Composable
fun SoniqPremium(soniq: SoniqAccount) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf<SoniqAccount.Premium?>(null) }
    var order by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf("") }

    fun run(block: suspend () -> Unit) {
        scope.launch {
            try { block() } catch (c: CancellationException) { throw c } catch (e: Exception) { message = e.message ?: "Something went wrong" }
        }
    }
    LaunchedEffect(Unit) { run { info = soniq.premium() } }

    Column {
        info?.let { p ->
            Text(if (p.active) "Premium until ${DateFormat.getDateInstance().format(Date(p.until * 1000))}" else "Free plan")
            p.plans.forEach { plan ->
                Text("${plan.name}: ₹${plan.rupees} for ${plan.days} days")
                p.gateways.forEach { gateway ->
                    TextButton(onClick = {
                        run {
                            val (id, url) = soniq.checkout(plan.id, gateway)
                            order = id
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                        }
                    }) { Text(if (gateway == "atlos") "Pay with crypto" else "Pay with UPI") }
                }
            }
            if (p.gateways.isEmpty()) Text("Checkout is not available right now")
        }
        TextButton(onClick = {
            run {
                order?.let { message = "Payment status: ${soniq.orderStatus(it)}" }
                info = soniq.premium()
            }
        }) { Text("Refresh status") }
        Text(message)
    }
}
