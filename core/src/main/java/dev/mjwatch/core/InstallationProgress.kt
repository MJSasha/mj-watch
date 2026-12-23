package dev.mjwatch.core

import org.json.JSONObject

/** Only protocol fields enter diagnostics; never SSH output, addresses or credentials. */
data class InstallationProgress(
 val stage:String="checking", val state:String="running", val code:String="", val updated:Long=0
) {
 val index:Int get()=stages.indexOf(stage).let {if(stage=="awaiting_app_verification")stages.lastIndex else it}
 val terminal:Boolean get()=state in listOf("failed","cancelled")
 val attention:Boolean get()=terminal||state=="unreachable"
 val diagnostic:String get()="stage=$stage\nstate=$state\ncode=${code.ifBlank{"none"}}\nupdated=$updated"
 companion object {
  val stages=listOf("checking","installing_torrserver","installing_mjwatch","securing","installing_search","verifying")
  fun from(json:JSONObject)=InstallationProgress(
   json.optString("stage").takeIf {it in stages+listOf("awaiting_app_verification","failed")} ?: "unknown",
   json.optString("state").takeIf {it in listOf("running","installed","failed","cancelled","unreachable")} ?: "unknown",
   json.optString("code").takeIf {it.matches(Regex("[A-Za-z0-9_]{1,80}"))}.orEmpty(),json.optLong("updated")
  )
 }
}
fun installationError(error:Throwable):String=when(error) {
 is IllegalArgumentException -> error.message?.takeIf {it in listOf(
  appTextOr(R.string.core_enter_an_ip_address_or_domain_without, "Укажите IP или домен без протокола и пути"),appTextOr(R.string.core_the_ssh_port_must_be_between_1, "SSH-порт должен быть от 1 до 65535"),appTextOr(R.string.core_installation_requires_the_root_user, "Для установки нужен пользователь root"),
  appTextOr(R.string.core_the_package_key_does_not_match_the, "Ключ поставки не совпадает с доверенным ключом приложения"),appTextOr(R.string.core_the_server_package_signature_could_not_be, "Подпись серверной поставки не прошла проверку"),
  appTextOr(R.string.core_update_the_app_to_use_this_server, "Обновите приложение для этой версии сервера"),appTextOr(R.string.core_the_server_package_failed_its_integrity_check, "Нарушена целостность серверной поставки")
 )} ?: appTextOr(R.string.core_check_your_ssh_settings_and_the_server, "Проверьте SSH-параметры и серверную поставку. Откройте подробности этапа.")
 else -> safeError(error)
}
fun installationFailure(code:String):String=when(code) {
 "unsupported_os" -> appTextOr(R.string.core_automatic_installation_supports_debian_and_ubuntu_with, "Автоустановка рассчитана на Debian и Ubuntu с apt и systemd.")
 "unsupported_python" -> appTextOr(R.string.core_automatic_installation_requires_python_3_9_or, "Для автоустановки нужен Python 3.9 или новее.")
 "missing_system_tools" -> appTextOr(R.string.core_required_system_commands_are_missing_apt_get, "Не найдены необходимые системные команды: apt-get, systemctl, useradd, id или chown.")
 "unsupported_system" -> appTextOr(R.string.core_linux_amd64_or_arm64_with_systemd_is, "Нужен Linux amd64/arm64 с systemd.")
 "insufficient_resources" -> appTextOr(R.string.core_insufficient_resources_you_need_500_mb_of, "Недостаточно ресурсов: нужно 500 МБ памяти и 2 ГиБ свободного места.")
 "cancelled_at_safe_boundary" -> appTextOr(R.string.core_installation_stopped_at_a_point_where_it, "Установка остановлена на безопасной границе. Её можно продолжить.")
 "existing_unit_conflict","existing_config_conflict","existing_account_conflict","existing_release_conflict" -> appTextOr(R.string.core_existing_services_or_files_were_found_on, "На сервере найдены существующие службы или файлы. Они не изменены: проверьте конфликт перед повтором.")
 "supply_integrity","manifest_version" -> appTextOr(R.string.core_the_server_package_failed_verification_check_the, "Не прошла проверка серверной поставки. Проверьте версию приложения и поставки.")
 "use_signed_update_for_version_change" -> appTextOr(R.string.core_a_different_server_version_is_already_installed, "Сервер другой версии уже установлен. Используйте обновление в разделе обслуживания.")
 "installation_identity_changed" -> appTextOr(R.string.core_the_address_or_architecture_differs_from_the, "Адрес или архитектура отличаются от начатой установки. Проверьте исходные параметры.")
 "command_failed_apt_get" -> appTextOr(R.string.core_the_system_packages_could_not_be_installed, "Не удалось установить системные пакеты. Проверьте доступ сервера к репозиториям и блокировку apt.")
 "command_failed_openssl" -> appTextOr(R.string.core_certificate_setup_or_package_signature_verification_failed, "Не прошла настройка сертификатов или проверка подписи поставки.")
 "command_failed_systemctl" -> appTextOr(R.string.core_the_system_service_could_not_be_started, "Не удалось запустить системную службу. Проверьте состояние служб на сервере.")
 "command_failed_curl" -> appTextOr(R.string.core_the_https_check_failed_on_the_server, "Не прошла HTTPS-проверка на сервере. Проверьте доступность службы и сертификат.")
 "CalledProcessError" -> appTextOr(R.string.core_a_system_command_failed_on_the_server, "Системная команда на сервере завершилась ошибкой. Проверьте пакеты, сеть и состояние служб.")
 "auth_health_failed","auth_not_enforced" -> appTextOr(R.string.core_the_secure_connection_check_failed_the_app, "Не прошла проверка защищённого подключения. Приложение не подключено.")
 else -> appTextOr(R.string.core_installation_is_incomplete_check_the_server_status, "Установка не завершена. Проверьте состояние сервера и подробности этапа.")
}
