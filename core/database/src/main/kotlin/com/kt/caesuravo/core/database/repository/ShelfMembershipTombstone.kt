package com.kt.caesuravo.core.database.repository

internal fun shelfMembershipTombstoneSyncId(bookSyncId: String, shelfSyncId: String): String =
    "shelf_membership:$bookSyncId:$shelfSyncId"
