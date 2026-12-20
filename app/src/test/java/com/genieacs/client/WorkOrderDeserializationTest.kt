package com.genieacs.client

import com.genieacs.client.data.model.DsBillingWorkOrder
import com.genieacs.client.data.network.DsBillingApiService
import com.google.gson.Gson
import org.junit.Assert.*
import org.junit.Test

class WorkOrderDeserializationTest {

    @Test
    fun testTicketWithStructuredPhotosFailsDefaultGson() {
        val json = """
        {
            "id": 35,
            "uuid": "test-uuid",
            "title": "Internet Loss",
            "status": "in_progress",
            "ticket": {
                "id": 10,
                "ticket_number": "TKT-10",
                "subject": "Loss",
                "status": "open",
                "photos": [
                    {"url": "https://example.com/photo1.jpg", "category": "before"}
                ]
            }
        }
        """.trimIndent()

        val gson = Gson()
        try {
            val wo = gson.fromJson(json, DsBillingWorkOrder::class.java)
            fail("Expected exception with raw Gson but got: $wo")
        } catch (e: Exception) {
            assertTrue(e is IllegalStateException || e.cause is IllegalStateException)
        }
    }

    @Test
    fun testTicketWithStructuredPhotosSucceedsWithCustomGson() {
        val json = """
        {
            "id": 35,
            "uuid": "test-uuid",
            "title": "Internet Loss",
            "status": "in_progress",
            "ticket": {
                "id": 10,
                "ticket_number": "TKT-10",
                "subject": "Loss",
                "status": "open",
                "photos": [
                    {"url": "https://example.com/photo1.jpg", "category": "before"},
                    {"path": "tickets/10/photo2.jpg", "category": "after"},
                    "https://example.com/photo3.jpg"
                ]
            }
        }
        """.trimIndent()

        val customGson = DsBillingApiService.createGson()
        val wo = customGson.fromJson(json, DsBillingWorkOrder::class.java)
        assertNotNull(wo)
        assertEquals(35L, wo.id)
        assertNotNull(wo.ticket)
        assertEquals(3, wo.ticket?.photos?.size)
        assertEquals("https://example.com/photo1.jpg", wo.ticket?.photos?.get(0))
        assertEquals("tickets/10/photo2.jpg", wo.ticket?.photos?.get(1))
        assertEquals("https://example.com/photo3.jpg", wo.ticket?.photos?.get(2))
    }

    @Test
    fun testEmptyArrayForObjectFieldsSucceedsWithCustomGson() {
        // PHP sometimes sends [] instead of null/{} when empty
        val json = """
        {
            "id": 36,
            "title": "PSB Test",
            "status": "pending",
            "customer": [],
            "ticket": [],
            "assigned_technician": [],
            "approver": [],
            "permissions": []
        }
        """.trimIndent()

        val customGson = DsBillingApiService.createGson()
        val wo = customGson.fromJson(json, DsBillingWorkOrder::class.java)
        assertNotNull(wo)
        assertEquals(36L, wo.id)
        assertNull(wo.customer)
        assertNull(wo.ticket)
        assertNull(wo.assigned_technician)
        assertNull(wo.approver)
        assertNotNull(wo.permissions)
        assertFalse(wo.permissions?.can_start ?: true)
    }

    @Test
    fun testWorkOrderJobTypeClassification() {
        fun wo(type: String?, sourceType: String? = null, title: String? = null, ticketId: Long? = null) =
            DsBillingWorkOrder(
                id = 1L,
                uuid = null,
                title = title,
                description = null,
                type = type,
                source_type = sourceType,
                status = "assigned",
                priority = "medium",
                scheduled_at = null,
                started_at = null,
                completed_at = null,
                customer_id = null,
                customer = null,
                ticket_id = ticketId
            )

        val psb = wo(type = "pasang_baru")
        assertTrue(psb.isPsbJob)
        assertFalse(psb.isTicketOrGangguanJob)
        assertEquals("Instalasi (PSB)", psb.typeDisplay)

        val gangguan = wo(type = "repair", ticketId = 12L)
        assertTrue(gangguan.isTicketOrGangguanJob)
        assertFalse(gangguan.isPsbJob)
        assertEquals("Tiket Gangguan", gangguan.typeDisplay)

        val maint = wo(type = "maintenance", sourceType = "maintenance")
        assertTrue(maint.isMaintenanceJob)
        assertFalse(maint.isTicketOrGangguanJob)
        assertEquals("Pemeliharaan", maint.typeDisplay)

        val survey = wo(type = "survey", sourceType = "survey")
        assertTrue(survey.isSurveyJob)
        assertFalse(survey.isTicketOrGangguanJob)
        assertEquals("Survey", survey.typeDisplay)

        val swap = wo(type = "swap_ont")
        assertTrue(swap.isSwapJob)
        assertFalse(swap.isTicketOrGangguanJob)
        assertEquals("Ganti ONT", swap.typeDisplay)

        val dismantle = wo(type = "cabut_ont")
        assertTrue(dismantle.isDismantleJob)
        assertFalse(dismantle.isTicketOrGangguanJob)
        assertEquals("Cabut ONT", dismantle.typeDisplay)
    }
}
