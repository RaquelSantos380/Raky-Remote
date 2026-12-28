# Aplicativo Android Raky Remote

Projeto Android nativo em Kotlin, com build automatizado pelo GitHub Actions.

## Implementado nesta primeira etapa

- Estrutura Gradle/Kotlin e manifesto Android.
- Tela inicial com pedido de consentimento de captura via MediaProjection.
- Serviço em primeiro plano com notificação persistente enquanto a captura está autorizada.
- Atalho para abrir as configurações de acessibilidade do Android.
- Serviço de acessibilidade declarado, sem coletar conteúdo de tela nem executar comandos ainda.
- Botão local para encerrar o serviço de captura.
- Workflow que compila um APK de depuração e publica o arquivo como artefato do GitHub Actions.

## Ainda não implementado

- Login Supabase no aplicativo e pareamento seguro do aparelho.
- Captura efetiva de frames e codificação de vídeo.
- WebRTC e sinalização com o painel web.
- Recepção de comandos autenticados e despacho de gestos.
- Teste em aparelho físico.

**Este APK inicial é apenas uma base de instalação e teste de permissões. Ele NÃO transmite a tela ao computador e NÃO permite controle remoto ainda.** A autorização MediaProjection é exibida pelo próprio Android e pode ser cancelada pelo usuário. O serviço exibe notificação enquanto ativo.

## Como obter o APK

Após o workflow `Build Raky Remote Android APK` terminar com sucesso:
1. Abra a aba **Actions** do repositório.
2. Abra a execução mais recente do workflow Android.
3. Baixe o artefato `raky-remote-debug-apk`.

O arquivo é um APK de depuração, não uma versão assinada para distribuição pública.
