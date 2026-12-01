package com.mehedi364.radiolink.online

import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.database.ChildEventListener
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener
import com.mehedi364.radiolink.data.Peer

/**
 * Firebase Realtime Database signaling for online rooms.
 *
 * Layout (all under /radiolink/v1/):
 *   rooms/{roomId}/peers/{peerId}              = { name, joinedAt, speaking }
 *   rooms/{roomId}/signals/{targetPeerId}/{pushId} = { from, type, sdp, candidate }
 *
 * If Firebase is not configured (no google-services.json / FirebaseApp init
 * fails), every method is a safe no-op and [isConfigured] is false.
 * Nothing here ever crashes without Firebase.
 */
class FirebaseSignaling {

    /** Handle returned by observe methods; pass it to [removeListener]. */
    class ListenerHandle internal constructor(
        internal val ref: DatabaseReference,
        internal val listener: Any
    )

    companion object {
        private const val TAG = "FirebaseSignaling"
        private const val ROOT = "radiolink/v1/rooms"
    }

    val isConfigured: Boolean
    private val database: FirebaseDatabase?

    private var currentRoomId: String? = null
    private var currentPeerId: String? = null

    init {
        var db: FirebaseDatabase? = null
        var configured = false
        try {
            FirebaseApp.getInstance()
            db = FirebaseDatabase.getInstance()
            configured = true
        } catch (e: Exception) {
            Log.w(TAG, "Firebase not configured; online mode disabled: ${e.message}")
        }
        database = db
        isConfigured = configured
    }

    private fun roomRef(roomId: String): DatabaseReference? =
        database?.getReference("$ROOT/$roomId")

    private fun peersRef(roomId: String): DatabaseReference? =
        roomRef(roomId)?.child("peers")

    /** Joins a room: writes our presence entry and arms onDisconnect cleanup. */
    fun joinRoom(roomId: String, peer: Peer) {
        val ref = peersRef(roomId)?.child(peer.id)
        if (ref == null) {
            Log.w(TAG, "joinRoom ignored: Firebase not configured")
            return
        }
        currentRoomId = roomId
        currentPeerId = peer.id
        ref.onDisconnect().removeValue()
        val presence = mapOf(
            "name" to peer.name,
            "joinedAt" to System.currentTimeMillis(),
            "speaking" to false
        )
        ref.setValue(presence)
    }

    /** Leaves the current room and removes our presence entry. */
    fun leaveRoom() {
        val roomId = currentRoomId
        val peerId = currentPeerId
        currentRoomId = null
        currentPeerId = null
        if (roomId == null || peerId == null) return
        val ref = peersRef(roomId)?.child(peerId)
        if (ref == null) {
            Log.w(TAG, "leaveRoom ignored: Firebase not configured")
            return
        }
        ref.onDisconnect().cancel()
        ref.removeValue()
    }

    /** Updates our speaking flag in the current room. */
    fun setSpeaking(speaking: Boolean) {
        val roomId = currentRoomId
        val peerId = currentPeerId
        if (roomId == null || peerId == null) return
        val ref = peersRef(roomId)?.child(peerId)?.child("speaking")
        if (ref == null) {
            Log.w(TAG, "setSpeaking ignored: Firebase not configured")
            return
        }
        ref.setValue(speaking)
    }

    /** Sends one signaling message (offer / answer / candidate) to a peer. */
    fun sendSignal(
        targetPeerId: String,
        type: String,
        sdp: String?,
        candidate: String?
    ) {
        val roomId = currentRoomId
        val from = currentPeerId
        if (roomId == null || from == null) return
        val ref = roomRef(roomId)?.child("signals")?.child(targetPeerId)
        if (ref == null) {
            Log.w(TAG, "sendSignal ignored: Firebase not configured")
            return
        }
        val signal = mutableMapOf<String, Any>("from" to from, "type" to type)
        if (sdp != null) signal["sdp"] = sdp
        if (candidate != null) signal["candidate"] = candidate
        ref.push().setValue(signal)
    }

    /** Observes the peer list of a room; callback fires on every change. */
    fun observePeers(roomId: String, onPeers: (List<Peer>) -> Unit): ListenerHandle? {
        val ref = peersRef(roomId)
        if (ref == null) {
            Log.w(TAG, "observePeers ignored: Firebase not configured")
            return null
        }
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val peers = mutableListOf<Peer>()
                for (child in snapshot.children) {
                    val id = child.key ?: continue
                    val name = child.child("name").getValue(String::class.java) ?: id
                    val joinedAt = child.child("joinedAt")
                        .getValue(Long::class.java) ?: 0L
                    peers.add(Peer(id = id, name = name, lastSeenAt = joinedAt))
                }
                onPeers(peers)
            }

            override fun onCancelled(error: DatabaseError) {
                Log.w(TAG, "observePeers cancelled: ${error.message}")
            }
        }
        ref.addValueEventListener(listener)
        return ListenerHandle(ref, listener)
    }

    /**
     * Observes incoming signals addressed to [myPeerId] in the current room.
     * Each signal is removed after delivery so it is not reprocessed.
     */
    fun observeSignals(
        myPeerId: String,
        onSignal: (from: String, type: String, sdp: String?, candidate: String?) -> Unit
    ): ListenerHandle? {
        val roomId = currentRoomId
        if (roomId == null) {
            Log.w(TAG, "observeSignals ignored: not in a room")
            return null
        }
        val ref = roomRef(roomId)?.child("signals")?.child(myPeerId)
        if (ref == null) {
            Log.w(TAG, "observeSignals ignored: Firebase not configured")
            return null
        }
        val listener = object : ChildEventListener {
            override fun onChildAdded(snapshot: DataSnapshot, previousChildName: String?) {
                val from = snapshot.child("from").getValue(String::class.java) ?: return
                val type = snapshot.child("type").getValue(String::class.java) ?: return
                val sdp = snapshot.child("sdp").getValue(String::class.java)
                val candidate = snapshot.child("candidate").getValue(String::class.java)
                snapshot.ref.removeValue()
                onSignal(from, type, sdp, candidate)
            }

            override fun onChildChanged(snapshot: DataSnapshot, previousChildName: String?) = Unit
            override fun onChildRemoved(snapshot: DataSnapshot) = Unit
            override fun onChildMoved(snapshot: DataSnapshot, previousChildName: String?) = Unit
            override fun onCancelled(error: DatabaseError) {
                Log.w(TAG, "observeSignals cancelled: ${error.message}")
            }
        }
        ref.addChildEventListener(listener)
        return ListenerHandle(ref, listener)
    }

    /** Removes a listener previously returned by observePeers/observeSignals. */
    fun removeListener(handle: ListenerHandle?) {
        if (handle == null) return
        when (val listener = handle.listener) {
            is ValueEventListener -> handle.ref.removeEventListener(listener)
            is ChildEventListener -> handle.ref.removeEventListener(listener)
        }
    }

    /**
     * Observes which peer ids in a room currently have speaking=true.
     * The Peer model carries no speaking flag, so this is a separate
     * observation used by WebRtcManager.remoteSpeakers.
     */
    fun observeSpeaking(roomId: String, onSpeakers: (List<String>) -> Unit): ListenerHandle? {
        val ref = peersRef(roomId)
        if (ref == null) {
            Log.w(TAG, "observeSpeaking ignored: Firebase not configured")
            return null
        }
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val speakers = mutableListOf<String>()
                for (child in snapshot.children) {
                    val id = child.key ?: continue
                    val speaking = child.child("speaking")
                        .getValue(Boolean::class.java) ?: false
                    if (speaking) speakers.add(id)
                }
                onSpeakers(speakers)
            }

            override fun onCancelled(error: DatabaseError) {
                Log.w(TAG, "observeSpeaking cancelled: ${error.message}")
            }
        }
        ref.addValueEventListener(listener)
        return ListenerHandle(ref, listener)
    }

    /**
     * One-shot check whether a room currently has any peers.
     * Used by [ChannelRepository.scanOnline]. Reports false when Firebase
     * is not configured.
     */
    internal fun checkRoomHasPeers(roomId: String, onResult: (Boolean) -> Unit) {
        val ref = peersRef(roomId)
        if (ref == null) {
            Log.w(TAG, "checkRoomHasPeers ignored: Firebase not configured")
            onResult(false)
            return
        }
        ref.addListenerForSingleValueEvent(object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                onResult(snapshot.exists() && snapshot.hasChildren())
            }

            override fun onCancelled(error: DatabaseError) {
                Log.w(TAG, "checkRoomHasPeers cancelled: ${error.message}")
                onResult(false)
            }
        })
    }
}
