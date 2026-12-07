package com.example.periodwidget

import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/**
 * Data access plus the observable state the UI renders.
 *
 * Without Room there is no Flow to collect, so the state is reloaded explicitly
 * after every write. One table and one screen makes that the simpler contract.
 */
class PeriodRepository(private val store: PeriodStore) {

    suspend fun all(): List<PeriodEntity> = withContext(Dispatchers.IO) { store.all() }

    suspend fun add(startDate: String, endDate: String?, length: Int) =
        withContext(Dispatchers.IO) { store.upsert(startDate, endDate, length) }

    /** "这天来了" — inserts the start, or leaves an existing record alone. */
    suspend fun markStart(startDate: String) =
        withContext(Dispatchers.IO) { store.markStart(startDate) }

    /** "这天走了" — closes the period that covers that day. */
    suspend fun markEnd(endDate: String): String? =
        withContext(Dispatchers.IO) { store.markEnd(endDate) }

    suspend fun reopen(startDate: String) = withContext(Dispatchers.IO) { store.clearEnd(startDate) }

    suspend fun remove(startDate: String) = withContext(Dispatchers.IO) { store.delete(startDate) }

    suspend fun clear() = withContext(Dispatchers.IO) { store.clear() }

    suspend fun allSymptoms(): Map<String, PeriodSymptom> =
        withContext(Dispatchers.IO) { store.allSymptoms() }

    suspend fun saveSymptom(symptom: PeriodSymptom) =
        withContext(Dispatchers.IO) { store.upsertSymptom(symptom) }
}

class PeriodViewModel(private val repository: PeriodRepository) : ViewModel() {

    private val _periods = MutableLiveData<List<PeriodEntity>>(emptyList())
    val periods: LiveData<List<PeriodEntity>> = _periods

    private val _stats = MutableLiveData(CycleStats())
    val stats: LiveData<CycleStats> = _stats

    private val _todayStatus = MutableLiveData("正在读取…")
    val todayStatus: LiveData<String> = _todayStatus

    /** Short-lived message for actions that need explaining (e.g. "no period to close"). */
    private val _notice = MutableLiveData<String?>(null)
    val notice: LiveData<String?> = _notice

    private val _symptoms = MutableLiveData<Map<String, PeriodSymptom>>(emptyMap())
    val symptoms: LiveData<Map<String, PeriodSymptom>> = _symptoms

    private val _symptomInsight = MutableLiveData<SymptomInsight?>(null)
    val symptomInsight: LiveData<SymptomInsight?> = _symptomInsight

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            val list = repository.all()
            val computed = CycleCalculator.computeStats(list)
            val symptomMap = repository.allSymptoms()
            _periods.value = list
            _stats.value = computed
            _symptoms.value = symptomMap
            _symptomInsight.value = SymptomAnalyzer.analyze(list, symptomMap)
            _todayStatus.value = CycleCalculator.describeToday(list, computed)
        }
    }

    fun saveSymptom(symptom: PeriodSymptom) {
        viewModelScope.launch {
            repository.saveSymptom(symptom)
            refresh()
        }
    }

    /** One-tap marking. [start] on its own opens a still-running record. */
    fun markArrived(date: LocalDate) {
        viewModelScope.launch {
            repository.markStart(date.toString())
            refresh()
        }
    }

    /** Closes the period covering [date]; reports when there is nothing to close. */
    fun markDeparted(date: LocalDate) {
        viewModelScope.launch {
            val updated = repository.markEnd(date.toString())
            if (updated == null) {
                _notice.value = "这一天之前还没有经期记录，先标「来了」"
            } else {
                _notice.value = null
            }
            refresh()
        }
    }

    fun reopen(startDate: String) {
        viewModelScope.launch {
            repository.reopen(startDate)
            refresh()
        }
    }

    /** Legacy path: a complete record with a chosen length. */
    fun addPeriod(startDate: String, length: Int) {
        viewModelScope.launch {
            val start = CycleCalculator.parseDate(startDate)
            val end = start?.plusDays((length - 1).toLong())?.toString()
            repository.add(startDate, end, length)
            refresh()
        }
    }

    fun removePeriod(startDate: String) {
        viewModelScope.launch {
            repository.remove(startDate)
            refresh()
        }
    }

    fun clearAll() {
        viewModelScope.launch {
            repository.clear()
            refresh()
        }
    }

    fun consumeNotice() {
        _notice.value = null
    }

    class Factory(private val repository: PeriodRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return PeriodViewModel(repository) as T
        }
    }
}
