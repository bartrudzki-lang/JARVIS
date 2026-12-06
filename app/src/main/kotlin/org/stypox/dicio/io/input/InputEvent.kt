/*
 * Taken from /e/OS Assistant
 *
 * Copyright (C) 2024 MURENA SAS
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */

package org.stypox.dicio.io.input

sealed interface InputEvent {

    data class Partial(

        val utterance: String

    ) : InputEvent

    data class Final(

        val utterances: List<Pair<String, Float>>,

        val isVoice: Boolean = false

    ) : InputEvent

    data object None : InputEvent

    data class Error(

        val throwable: Throwable

    ) : InputEvent
}
