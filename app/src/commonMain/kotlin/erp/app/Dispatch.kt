package erp.app

import kotlinx.coroutines.CoroutineDispatcher

/** Engelleyici işler (dosya, ağ, kilit penceresi) için iş parçacığı havuzu; her platform kendi karşılığını verir. */
expect val BlockingDispatcher: CoroutineDispatcher
