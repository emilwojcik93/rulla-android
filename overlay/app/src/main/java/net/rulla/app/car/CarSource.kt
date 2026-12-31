// SPDX-License-Identifier: GPL-3.0-or-later
package net.rulla.app.car

import io.github.aedev.flow.data.local.VideoQuality

/** The default quality of Flow as the player reads it while a car takes the film. The stored choice stays. */
fun limitForCar(chosen: VideoQuality): VideoQuality {
    val lines = Looks.limitSource(chosen.height, Car.sourceMost())
    return if (lines == chosen.height) chosen else VideoQuality.fromHeight(lines)
}

/** The most lines that Flow takes by itself: [height], and not above the limit of the car. */
fun sourceCap(height: Int): Int = Car.sourceMost().let { if (it > 0) minOf(it, height) else height }
