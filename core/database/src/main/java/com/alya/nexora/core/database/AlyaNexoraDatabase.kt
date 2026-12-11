package com.alya.nexora.core.database

import androidx.room.Database
import androidx.room.RoomDatabase
import com.alya.nexora.core.database.dao.ChatDao
import com.alya.nexora.core.database.dao.FolderDao
import com.alya.nexora.core.database.dao.MessageDao
import com.alya.nexora.core.database.dao.MessageHoleDao
import com.alya.nexora.core.database.dao.MessageTombstoneDao
import com.alya.nexora.core.database.dao.MetaDao
import com.alya.nexora.core.database.dao.OutgoingMediaSendDao
import com.alya.nexora.core.database.dao.OutgoingTextSendDao
import com.alya.nexora.core.database.dao.PeerDao
import com.alya.nexora.core.database.dao.ProfileCommonDao
import com.alya.nexora.core.database.dao.ProfileMediaDao
import com.alya.nexora.core.database.dao.ProfileMembersDao
import com.alya.nexora.core.database.dao.ProfileTabsDao
import com.alya.nexora.core.database.dao.ScheduledMessageDao
import com.alya.nexora.core.database.dao.SponsorDao
import com.alya.nexora.core.database.dao.UpdateCursorDao
import com.alya.nexora.core.database.entity.ChatEntity
import com.alya.nexora.core.database.entity.FolderEntity
import com.alya.nexora.core.database.entity.MessageEntity
import com.alya.nexora.core.database.entity.MessageHoleEntity
import com.alya.nexora.core.database.entity.MessageTombstoneEntity
import com.alya.nexora.core.database.entity.MetaEntity
import com.alya.nexora.core.database.entity.OutgoingMediaBatchEntity
import com.alya.nexora.core.database.entity.OutgoingMediaItemEntity
import com.alya.nexora.core.database.entity.OutgoingTextSendEntity
import com.alya.nexora.core.database.entity.PeerEntity
import com.alya.nexora.core.database.entity.ProfileCommonEntity
import com.alya.nexora.core.database.entity.ProfileMediaEntity
import com.alya.nexora.core.database.entity.ProfileMemberEntity
import com.alya.nexora.core.database.entity.ProfileTabsEntity
import com.alya.nexora.core.database.entity.ScheduledMessageEntity
import com.alya.nexora.core.database.entity.ScheduledQueueRevisionEntity
import com.alya.nexora.core.database.entity.SponsorEntity
import com.alya.nexora.core.database.entity.UpdateBatchReceiptEntity
import com.alya.nexora.core.database.entity.UpdateCursorEntity

@Database(
    entities = [
        MetaEntity::class,
        ChatEntity::class,
        FolderEntity::class,
        OutgoingMediaBatchEntity::class,
        OutgoingMediaItemEntity::class,
        OutgoingTextSendEntity::class,
        ScheduledMessageEntity::class,
        ScheduledQueueRevisionEntity::class,
        MessageEntity::class,
        MessageTombstoneEntity::class,
        MessageHoleEntity::class,
        UpdateCursorEntity::class,
        UpdateBatchReceiptEntity::class,
        PeerEntity::class,
        ProfileTabsEntity::class,
        ProfileMemberEntity::class,
        ProfileMediaEntity::class,
        ProfileCommonEntity::class,
        SponsorEntity::class,
    ],
    version = DatabaseProvider.SCHEMA_VERSION,
    exportSchema = true,
)
abstract class AlyaNexoraDatabase : RoomDatabase() {
    abstract fun metaDao(): MetaDao

    abstract fun chatDao(): ChatDao

    abstract fun folderDao(): FolderDao

    abstract fun outgoingMediaSendDao(): OutgoingMediaSendDao

    abstract fun outgoingTextSendDao(): OutgoingTextSendDao

    abstract fun scheduledMessageDao(): ScheduledMessageDao

    abstract fun messageDao(): MessageDao

    abstract fun messageTombstoneDao(): MessageTombstoneDao

    abstract fun messageHoleDao(): MessageHoleDao

    abstract fun updateCursorDao(): UpdateCursorDao

    abstract fun peerDao(): PeerDao

    abstract fun profileTabsDao(): ProfileTabsDao

    abstract fun profileMembersDao(): ProfileMembersDao

    abstract fun profileMediaDao(): ProfileMediaDao

    abstract fun profileCommonDao(): ProfileCommonDao

    abstract fun sponsorDao(): SponsorDao
}
