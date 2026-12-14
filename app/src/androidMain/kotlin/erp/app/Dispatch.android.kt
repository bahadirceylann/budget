package erp.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO

actual val BlockingDispatcher = Dispatchers.IO
