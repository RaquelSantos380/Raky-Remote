# Aplicativo Android auxiliar

O app será desenvolvido em Kotlin.

## Componentes planejados

- Tela de pareamento e revogação de sessão.
- MediaProjection: solicitar consentimento do Android para compartilhar a tela.
- Foreground service com notificação persistente durante transmissão.
- AccessibilityService: executar somente gestos que o usuário habilitou explicitamente.
- Canal WSS autenticado para receber comandos do painel.
- Botão local de emergência para interromper toda automação.

## Importante

Este diretório ainda não contém um APK instalável. A implementação nativa e a assinatura/build precisam ser adicionadas e testadas em um dispositivo Android real. O app não deve ocultar captura, contornar permissões ou operar sem consentimento.
