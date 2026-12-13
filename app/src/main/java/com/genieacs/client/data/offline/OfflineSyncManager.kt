package com.genieacs.client.data.offline

import android.content.Context
import com.genieacs.client.data.model.DsBillingBootstrapData
import com.genieacs.client.data.model.DsBillingCustodyItem
import com.genieacs.client.data.model.DsBillingOdp
import com.genieacs.client.data.model.DsBillingOfflineAction
import com.genieacs.client.data.model.DsBillingSyncBatchResponse
import com.genieacs.client.data.model.DsBillingWorkOrder
import com.genieacs.client.data.network.DsBillingApiService
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

class OfflineSyncManager(private val context: Context) {

    private val gson = DsBillingApiService.createGson()
    private val filesDir: File = context.filesDir

    private val fileWorkOrders = File(filesDir, "offline_work_orders.json")
    private val fileCustody = File(filesDir, "offline_custody.json")
    private val fileOdps = File(filesDir, "offline_odps.json")
    private val fileQueue = File(filesDir, "offline_action_queue.json")
    private val fileMeta = File(filesDir, "offline_sync_meta.json")

    suspend fun saveBootstrapCache(data: DsBillingBootstrapData) = withContext(Dispatchers.IO) {
        try {
            fileWorkOrders.writeText(gson.toJson(data.work_orders))
            fileCustody.writeText(gson.toJson(data.custody_items))
            fileOdps.writeText(gson.toJson(data.odps))

            val meta = mapOf(
                "last_bootstrap" to SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date()),
                "server_time" to data.server_time,
                "work_orders_count" to data.work_orders_count.toString()
            )
            fileMeta.writeText(gson.toJson(meta))
        } catch (_: Exception) {}
    }

    suspend fun getCachedWorkOrders(): List<DsBillingWorkOrder> = withContext(Dispatchers.IO) {
        if (!fileWorkOrders.exists()) return@withContext emptyList()
        try {
            val json = fileWorkOrders.readText()
            val type = object : TypeToken<List<DsBillingWorkOrder>>() {}.type
            gson.fromJson<List<DsBillingWorkOrder>>(json, type) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun getCachedCustodyItems(): List<DsBillingCustodyItem> = withContext(Dispatchers.IO) {
        if (!fileCustody.exists()) return@withContext emptyList()
        try {
            val json = fileCustody.readText()
            val type = object : TypeToken<List<DsBillingCustodyItem>>() {}.type
            gson.fromJson<List<DsBillingCustodyItem>>(json, type) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun getCachedOdps(): List<DsBillingOdp> = withContext(Dispatchers.IO) {
        if (!fileOdps.exists()) return@withContext emptyList()
        try {
            val json = fileOdps.readText()
            val type = object : TypeToken<List<DsBillingOdp>>() {}.type
            gson.fromJson<List<DsBillingOdp>>(json, type) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun queueAction(
        actionType: String,
        workOrderId: Long? = null,
        payload: Map<String, Any?> = emptyMap()
    ) = withContext(Dispatchers.IO) {
        val current = getPendingActions().toMutableList()
        val action = DsBillingOfflineAction(
            uuid = UUID.randomUUID().toString(),
            action_type = actionType,
            work_order_id = workOrderId,
            payload = payload,
            client_timestamp = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).format(Date())
        )
        current.add(action)
        saveQueue(current)
    }

    suspend fun getPendingActions(): List<DsBillingOfflineAction> = withContext(Dispatchers.IO) {
        if (!fileQueue.exists()) return@withContext emptyList()
        try {
            val json = fileQueue.readText()
            val type = object : TypeToken<List<DsBillingOfflineAction>>() {}.type
            gson.fromJson<List<DsBillingOfflineAction>>(json, type) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun getPendingCount(): Int {
        return getPendingActions().size
    }

    private fun saveQueue(actions: List<DsBillingOfflineAction>) {
        fileQueue.writeText(gson.toJson(actions))
    }

    suspend fun flushQueueToServer(apiService: DsBillingApiService): Result<DsBillingSyncBatchResponse> = withContext(Dispatchers.IO) {
        val queue = getPendingActions()
        if (queue.isEmpty()) {
            return@withContext Result.success(
                DsBillingSyncBatchResponse(
                    success = true,
                    message = "Tidak ada antrean aksi offline.",
                    processed_count = 0,
                    success_count = 0,
                    failed_count = 0
                )
            )
        }

        val res = apiService.syncOfflineBatch(queue)
        res.onSuccess { batchRes ->
            val successfulUuids = batchRes.results
                .filter { it.status == "success" }
                .map { it.uuid }
                .toSet()

            // Keep only items that failed so they can be retried
            val remaining = queue.filterNot { successfulUuids.contains(it.uuid) }
            saveQueue(remaining)
        }
        res
    }

    fun getLastSyncTime(): String? {
        if (!fileMeta.exists()) return null
        return try {
            val json = fileMeta.readText()
            val type = object : TypeToken<Map<String, String>>() {}.type
            val map: Map<String, String>? = gson.fromJson(json, type)
            map?.get("last_bootstrap")
        } catch (_: Exception) {
            null
        }
    }
}
