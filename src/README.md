# Implementação

Hugo cria o projeto Maven na raiz com as convenções src/main/java e src/test/java. Organizar o código por pedido, seleção de serviços, pesquisa, avaliação, classificação e persistência. Separar as funções de transformação das rotas Camel permite testar cada etapa com os exemplos dos anexos antes de ligar Kafka. Cada rota conserva analysisId e deadlineAt, gera um novo messageId para a saída e referencia a entrada em causationId.
