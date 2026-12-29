/*
 * Pətək — multi-agent AI test platform. https://github.com/aslan564/Petek
 * Copyright (c) 2026 Kodcraft. Author: Aslan Aslanov.
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in
 * compliance with the License. You may obtain a copy of the License at https://www.apache.org/licenses/LICENSE-2.0
 * Unless required by applicable law or agreed to in writing, software distributed under the License is
 * distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and limitations under the License.
 */

package az.petek.evidence.infrastructure

import az.petek.core.ids.RunId
import az.petek.core.ids.WorkspaceId
import az.petek.core.sqlite.SqliteDatabase
import az.petek.evidence.domain.RunRecord
import az.petek.evidence.domain.RunRepository
import az.petek.evidence.domain.RunResource
import az.petek.evidence.domain.RunResult
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.core.less
import org.jetbrains.exposed.v1.core.neq
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insertIgnore
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import java.time.Instant

/**
 * Runs and the external resources they created, persisted in SQLite.
 *
 * - [create] refuses a run id that already exists: a run is created exactly once, by the orchestrator.
 * - [finish] refuses an unknown run, so a lost run row surfaces instead of the result silently vanishing.
 * - Resources are a set per run: adding the same (kind, external id) twice keeps the first registration, and
 *   removing a missing resource is a no-op, so teardown can be retried safely.
 */
internal class SqliteRunRepository(
    private val db: SqliteDatabase,
) : RunRepository {
    override suspend fun create(run: RunRecord) {
        val inserted =
            db.write {
                RunTable
                    .insertIgnore {
                        it[runId] = run.runId
                        it[runTag] = run.runTag
                        it[campaignHash] = run.campaignHash
                        it[campaignName] = run.campaignName
                        it[seed] = run.seed
                        it[target] = run.target
                        it[startedAt] = run.startedAt
                        it[endedAt] = run.endedAt
                        it[result] = run.result
                        it[repeatGroup] = run.repeatGroup
                        it[repeatIndex] = run.repeatIndex
                        it[workspaceId] = run.workspaceId.value
                        it[release] = run.release
                        it[openTesting] = run.openTesting
                    }.insertedCount
            }
        require(inserted == 1) { "Run ${run.runId} already exists" }
    }

    override suspend fun finish(
        runId: RunId,
        result: RunResult,
        endedAt: Instant,
    ) {
        val updated =
            db.write {
                RunTable.update({ RunTable.runId eq runId }) {
                    it[RunTable.result] = result
                    it[RunTable.endedAt] = endedAt
                }
            }
        require(updated == 1) { "Cannot finish unknown run $runId" }
    }

    override suspend fun find(runId: RunId): RunRecord? =
        db.read {
            RunTable
                .selectAll()
                .where { RunTable.runId eq runId }
                .firstOrNull()
                ?.toRunRecord()
        }

    override suspend fun latest(): RunRecord? =
        db.read {
            RunTable
                .selectAll()
                .orderBy(RunTable.startedAt to SortOrder.DESC, RunTable.seq to SortOrder.DESC)
                .limit(1)
                .firstOrNull()
                ?.toRunRecord()
        }

    override suspend fun list(limit: Int): List<RunRecord> {
        require(limit > 0) { "limit must be positive, was $limit" }
        return db.read {
            RunTable
                .selectAll()
                .orderBy(RunTable.startedAt to SortOrder.DESC, RunTable.seq to SortOrder.DESC)
                .limit(limit)
                .map { it.toRunRecord() }
        }
    }

    override suspend fun latestFinished(
        campaignName: String,
        except: RunId,
        release: String?,
        startedBefore: Instant?,
        outsideGroup: String?,
    ): RunRecord? =
        db.read {
            RunTable
                .selectAll()
                .where {
                    var matches: Op<Boolean> =
                        (RunTable.campaignName eq campaignName) and (RunTable.runId neq except) and
                            (RunTable.result neq RunResult.RUNNING)
                    if (release != null) matches = matches and (RunTable.release eq release)
                    if (startedBefore != null) matches = matches and (RunTable.startedAt less startedBefore)
                    if (outsideGroup != null) {
                        matches = matches and (RunTable.repeatGroup.isNull() or (RunTable.repeatGroup neq outsideGroup))
                    }
                    matches
                }.orderBy(RunTable.startedAt to SortOrder.DESC, RunTable.seq to SortOrder.DESC)
                .limit(1)
                .firstOrNull()
                ?.toRunRecord()
        }

    override suspend fun byRepeatGroup(group: String): List<RunRecord> =
        db.read {
            RunTable
                .selectAll()
                .where { RunTable.repeatGroup eq group }
                .orderBy(
                    RunTable.repeatIndex to SortOrder.ASC_NULLS_LAST,
                    RunTable.startedAt to SortOrder.ASC,
                    RunTable.seq to SortOrder.ASC,
                ).map { it.toRunRecord() }
        }

    override suspend fun addResource(resource: RunResource) {
        db.write {
            RunResourceTable.insertIgnore {
                it[runId] = resource.runId
                it[kind] = resource.kind
                it[externalId] = resource.externalId
                it[createdAt] = resource.createdAt
            }
        }
    }

    override suspend fun resources(runId: RunId): List<RunResource> =
        db.read {
            RunResourceTable
                .selectAll()
                .where { RunResourceTable.runId eq runId }
                .orderBy(RunResourceTable.createdAt to SortOrder.ASC, RunResourceTable.seq to SortOrder.ASC)
                .map { it.toRunResource() }
        }

    override suspend fun removeResource(
        runId: RunId,
        kind: String,
        externalId: String,
    ) {
        db.write {
            RunResourceTable.deleteWhere {
                (RunResourceTable.runId eq runId) and
                    (RunResourceTable.kind eq kind) and
                    (RunResourceTable.externalId eq externalId)
            }
        }
    }
}

private fun ResultRow.toRunRecord() =
    RunRecord(
        runId = this[RunTable.runId],
        runTag = this[RunTable.runTag],
        campaignHash = this[RunTable.campaignHash],
        campaignName = this[RunTable.campaignName],
        seed = this[RunTable.seed],
        target = this[RunTable.target],
        startedAt = this[RunTable.startedAt],
        endedAt = this[RunTable.endedAt],
        result = this[RunTable.result],
        repeatGroup = this[RunTable.repeatGroup],
        repeatIndex = this[RunTable.repeatIndex],
        workspaceId = WorkspaceId(this[RunTable.workspaceId]),
        release = this[RunTable.release],
        openTesting = this[RunTable.openTesting],
    )

private fun ResultRow.toRunResource() =
    RunResource(
        runId = this[RunResourceTable.runId],
        kind = this[RunResourceTable.kind],
        externalId = this[RunResourceTable.externalId],
        createdAt = this[RunResourceTable.createdAt],
    )
