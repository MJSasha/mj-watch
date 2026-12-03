package dev.mjwatch.core

fun serverUpdateFailure(code:String):String=when(code) {
 "health_failed" -> appTextOr(R.string.core_the_server_failed_its_health_check_and, "Сервер не прошёл проверку работоспособности. Результат отката тоже не подтверждён. Не запускайте обновление повторно: проверьте состояние MJWatch и TorrServer и журнал сервера.")
 "update_failed_binary_rollback_confirmed" -> appTextOr(R.string.core_the_new_version_failed_verification_the_server, "Новая версия не прошла проверку. Сервер вернулся к прежней версии и подтвердил её работоспособность.")
 "already_installed" -> appTextOr(R.string.core_the_selected_version_is_already_installed_return, "Выбранная версия уже установлена. Вернитесь в обслуживание, чтобы проверить текущую версию.")
 "not_newer_release" -> appTextOr(R.string.core_the_selected_package_is_no_newer_than, "Выбранный пакет не новее установленной версии. Выберите более новую поставку.")
 "incompatible_release", "supply_integrity" -> appTextOr(R.string.core_the_server_rejected_the_update_package_select, "Сервер отклонил пакет обновления. Выберите встроенную поставку из свежей версии приложения.")
 "supply_unavailable_or_invalid", "supply_limit" -> appTextOr(R.string.core_the_server_could_not_download_and_verify, "Сервер не смог скачать и проверить подписанную поставку.")
 "operation_not_found" -> appTextOr(R.string.core_the_server_did_not_register_the_operation, "Сервер не зарегистрировал операцию. Можно запустить обновление снова.")
 else -> appTextOr(R.string.core_the_server_did_not_confirm_the_update, "Сервер не подтвердил обновление. Проверьте его состояние перед новой попыткой. Код ошибки доступен в подробностях.")
}
