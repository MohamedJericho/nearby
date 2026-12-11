package chat.jericho.nearby.data

import android.content.ContentValues
import android.content.Context
import chat.jericho.nearby.model.Message
import chat.jericho.nearby.model.Peer

class Store(context: Context) {
    private val helper = Db(context.applicationContext)
    private val cipher = LocalCipher()

    fun savePeer(peer: Peer) {
        val values = ContentValues().apply {
            put("id", peer.id)
            put("name", peer.name)
            put("public_key", peer.publicKey)
            put("fingerprint", peer.fingerprint)
            put("paired_at", peer.pairedAt)
        }
        helper.writableDatabase.insertWithOnConflict("peers", null, values, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun peer(id: String): Peer? {
        helper.readableDatabase.query(
            "peers", arrayOf("id", "name", "public_key", "fingerprint", "paired_at"),
            "id = ?", arrayOf(id), null, null, null,
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            return Peer(
                id = cursor.getString(0),
                name = cursor.getString(1),
                publicKey = cursor.getBlob(2),
                fingerprint = cursor.getString(3),
                pairedAt = cursor.getLong(4),
            )
        }
    }

    fun peers(): List<Peer> {
        val result = mutableListOf<Peer>()
        helper.readableDatabase.query(
            "peers", arrayOf("id", "name", "public_key", "fingerprint", "paired_at"),
            null, null, null, null, "paired_at DESC",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result += Peer(
                    id = cursor.getString(0),
                    name = cursor.getString(1),
                    publicKey = cursor.getBlob(2),
                    fingerprint = cursor.getString(3),
                    pairedAt = cursor.getLong(4),
                )
            }
        }
        return result
    }

    fun addMessage(peerId: String, outgoing: Boolean, body: String, state: Int): Message {
        val now = System.currentTimeMillis()
        val values = ContentValues().apply {
            put("peer_id", peerId)
            put("outgoing", if (outgoing) 1 else 0)
            put("sent_at", now)
            put("body", cipher.seal(body.toByteArray(Charsets.UTF_8)))
            put("state", state)
        }
        val id = helper.writableDatabase.insert("messages", null, values)
        return Message(id, peerId, outgoing, now, body, state)
    }

    fun updateState(messageId: Long, state: Int) {
        val values = ContentValues().apply { put("state", state) }
        helper.writableDatabase.update("messages", values, "id = ?", arrayOf(messageId.toString()))
    }

    fun messages(peerId: String, limit: Int = 500): List<Message> {
        val result = mutableListOf<Message>()
        helper.readableDatabase.query(
            "messages", arrayOf("id", "peer_id", "outgoing", "sent_at", "body", "state"),
            "peer_id = ?", arrayOf(peerId), null, null, "sent_at ASC", limit.toString(),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val body = cipher.open(cursor.getBlob(4))
                result += Message(
                    id = cursor.getLong(0),
                    peerId = cursor.getString(1),
                    outgoing = cursor.getInt(2) == 1,
                    sentAt = cursor.getLong(3),
                    body = String(body, Charsets.UTF_8),
                    state = cursor.getInt(5),
                )
            }
        }
        return result
    }
}
