package nz.stridesync.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import nz.stridesync.core.database.PersonalRecordKey
import nz.stridesync.core.database.PersonalRecordStatus
import nz.stridesync.core.database.entity.FitnessTestResultEntity
import nz.stridesync.core.database.entity.PersonalRecordEntity
import nz.stridesync.core.database.entity.TestScheduleEntity

@Dao
interface TestsAndRecordsDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertFitnessTestResult(result: FitnessTestResultEntity)

    @Query("SELECT * FROM fitness_test_results WHERE test_type = :testType ORDER BY performed_local_date DESC")
    suspend fun getFitnessTestsByType(testType: String): List<FitnessTestResultEntity>

    @Query("SELECT * FROM fitness_test_results ORDER BY performed_local_date DESC")
    fun observeAllFitnessTests(): kotlinx.coroutines.flow.Flow<List<FitnessTestResultEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPersonalRecord(record: PersonalRecordEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPersonalRecords(records: List<PersonalRecordEntity>)

    @Query(
        """
        SELECT * FROM personal_records
        WHERE record_key = :recordKey AND status = 'CONFIRMED'
        ORDER BY value_numeric ASC
        """,
    )
    suspend fun getConfirmedByRecordKey(recordKey: PersonalRecordKey): List<PersonalRecordEntity>

    @Query(
        """
        SELECT * FROM personal_records
        WHERE status = :status
        ORDER BY sort_epoch_utc DESC
        """,
    )
    suspend fun getRecordsByStatus(status: PersonalRecordStatus): List<PersonalRecordEntity>

    @Query("SELECT * FROM personal_records ORDER BY record_key ASC, sort_epoch_utc DESC")
    suspend fun getAllPersonalRecords(): List<PersonalRecordEntity>

    @Query("SELECT * FROM personal_records ORDER BY record_key ASC, sort_epoch_utc DESC")
    fun observeAllPersonalRecords(): kotlinx.coroutines.flow.Flow<List<PersonalRecordEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTestSchedule(schedule: TestScheduleEntity)

    @Query("SELECT * FROM test_schedules ORDER BY test_type ASC")
    suspend fun getAllTestSchedules(): List<TestScheduleEntity>

    @Query("SELECT * FROM test_schedules ORDER BY test_type ASC")
    fun observeAllTestSchedules(): kotlinx.coroutines.flow.Flow<List<TestScheduleEntity>>

    @Query("DELETE FROM personal_records WHERE id = :id")
    suspend fun deletePersonalRecordById(id: String)

    @Query("DELETE FROM fitness_test_results WHERE id = :id")
    suspend fun deleteFitnessTestResultById(id: String)

    @Query("UPDATE personal_records SET is_current_anchor = 0 WHERE record_key = :recordKey")
    suspend fun clearAnchorForRecordKey(recordKey: PersonalRecordKey)
}
