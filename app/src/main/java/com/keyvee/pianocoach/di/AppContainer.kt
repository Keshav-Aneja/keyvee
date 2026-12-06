package com.keyvee.pianocoach.di

import android.content.Context

/**
 * Manual dependency container for the single-activity app.
 *
 * M0 deliberately keeps this small. Repositories, the database and the parser
 * are wired here by the main agent once the parallel workstreams land.
 */
class AppContainer(context: Context) {
    val applicationContext: Context = context.applicationContext
}
