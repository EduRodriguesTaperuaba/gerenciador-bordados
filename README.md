# Gerenciador de Bordados

Gerenciador de arquivos de código aberto para Android, feito para quem trabalha com bordado. Ele abre e mostra arquivos **DST** que outros gerenciadores não reconhecem.

## O que faz

- Navega por pastas e cartão SD
- Lê arquivos DST e mostra, para cada um:
  - miniatura do desenho
  - quantidade de pontos
  - tamanho do desenho (mm)
  - trocas de cor
- Mostra tamanho e data de cada arquivo

## Instalação

1. Abra a página de [Releases](../../releases) deste repositório.
2. Baixe o arquivo `.apk` da versão mais recente.
3. No celular, permita a instalação de apps de fontes desconhecidas e abra o APK.

## Compilar

Projeto Android (Kotlin). Pode ser aberto no Android Studio ou no AndroidIDE e compilado com Gradle:

```
./gradlew assembleRelease
```

## Contribuir

Sugestões e problemas são bem-vindos na aba **Issues**.

## Licença

MIT. Veja o arquivo [LICENSE](LICENSE).
