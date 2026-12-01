package com.kaddie.app

import com.kaddie.app.domain.receipt.IncomingDocuments
import com.kaddie.app.domain.receipt.isShareableReceiptType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IncomingDocumentsTests {
    @Test fun aSharedDocumentIsHandledOnlyOnce() {
        val incoming = IncomingDocuments()
        assertNull(incoming.take())
        incoming.offer("content://ticket-1")
        assertEquals("content://ticket-1", incoming.pending.value)
        assertEquals("content://ticket-1", incoming.take())
        assertNull(incoming.take())
        assertNull(incoming.pending.value)
    }

    @Test fun aNewShareReplacesAnUnreadOne() {
        val incoming = IncomingDocuments()
        incoming.offer("content://a")
        incoming.offer("content://b")
        assertEquals("content://b", incoming.take())
    }

    @Test fun onlyPdfsAndImagesAreAccepted() {
        assertTrue(isShareableReceiptType("application/pdf"))
        assertTrue(isShareableReceiptType("image/jpeg"))
        assertTrue(isShareableReceiptType("image/png"))
        assertFalse(isShareableReceiptType("text/plain"))
        assertFalse(isShareableReceiptType("application/zip"))
        assertFalse(isShareableReceiptType(null))
    }
}
