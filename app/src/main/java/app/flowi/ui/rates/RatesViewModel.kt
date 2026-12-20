package app.flowi.ui.rates

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.flowi.AppContainer
import app.flowi.data.repository.RefreshResult
import app.flowi.domain.currency.FxTable
import app.flowi.domain.model.AppSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.math.BigDecimal

/** Exchange rates in Settings and the converter. */
class RatesViewModel(private val c: AppContainer) : ViewModel() {

    val table: StateFlow<FxTable> = c.rates.observe().stateIn(viewModelScope, SharingStarted.Eagerly, FxTable.EMPTY)

    val lastUpdated: StateFlow<Long?> = c.rates.observeLastUpdated().stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val settings: StateFlow<AppSettings> = c.settings.observe().stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    private val _result = MutableStateFlow<RefreshResult?>(null)
    /** Outcome of the last "refresh now" in this screen. */
    val result: StateFlow<RefreshResult?> = _result.asStateFlow()

    fun refresh() {
        if (_refreshing.value) return
        _refreshing.value = true
        viewModelScope.launch {
            _result.value = c.rates.refresh(automatic = false)
            _refreshing.value = false
        }
    }

    fun setManual(base: String, quote: String, rate: BigDecimal) = viewModelScope.launch { c.rates.setManual(base, quote, rate) }

    fun clearManual(base: String, quote: String) = viewModelScope.launch { c.rates.clearManual(base, quote) }
}
