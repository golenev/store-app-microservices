package org.golenev.utils.kafka

import org.apache.kafka.clients.producer.ProducerConfig
import org.apache.kafka.common.serialization.StringSerializer
import org.golenev.config.Environment

/** Отправляет сообщения в Kafka по адресу [Environment.KAFKA_BOOTSTRAP] со строковыми ключами и значениями. */
class KafkaProducerImpl : AbstractKafkaProducer(createConfig()) {
    companion object {
        /** Возвращает настройки подключения к брокеру и сериализации ключа и значения через [StringSerializer]. */
        private fun createConfig(): KafkaProps = KafkaProps(Environment.KAFKA_BOOTSTRAP).apply {
            put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer::class.java.name)
            put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer::class.java.name)
        }
    }
}
