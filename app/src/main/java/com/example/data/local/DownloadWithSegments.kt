package com.example.data.local

import androidx.room.Embedded
import androidx.room.Relation

data class DownloadWithSegments(
    @Embedded val task: DownloadEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "taskId"
    )
    val segments: List<DownloadSegmentEntity>
)
