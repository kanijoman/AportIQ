package com.aportiq.core.data

import androidx.room.RoomDatabase
import androidx.room.withTransaction

/** Runs a block as one database transaction, so a check and the write it guards cannot interleave with others. */
interface TransactionRunner {
    suspend fun <R> inTransaction(block: suspend () -> R): R
}

fun RoomDatabase.transactionRunner(): TransactionRunner = object : TransactionRunner {
    override suspend fun <R> inTransaction(block: suspend () -> R): R = withTransaction { block() }
}
