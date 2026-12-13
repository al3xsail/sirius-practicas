package es.reservanautica.sirius

import kotlinx.coroutines.flow.MutableStateFlow

object Estado {
    val ui = MutableStateFlow(EstadoUi())
}
