"""Kiểm tra ACL với hai kết nối AMQP thật, không dùng quyền quản trị."""
from contextlib import closing
from secrets import token_hex

import pika


def connect(cfg, account):
    return pika.BlockingConnection(pika.ConnectionParameters(
        host=cfg['RABBITMQ_HOST'], port=int(cfg['RABBITMQ_AMQP_PORT']),
        virtual_host=cfg['RABBITMQ_VHOST'],
        credentials=pika.PlainCredentials(cfg[account + '_USERNAME'], cfg[account + '_PASSWORD']),
        blocked_connection_timeout=10, socket_timeout=5))


def denied(connection, operation, label):
    channel = connection.channel()
    try:
        operation(channel)
    except pika.exceptions.ChannelClosedByBroker as error:
        if error.reply_code != 403:
            raise
        print('OK AMQP 403', label)
    else:
        raise RuntimeError('Unexpected permission: ' + label)


def check_amqp(cfg):
    exchange = cfg['RABBITMQ_SUBMISSION_EXCHANGE']
    queue = cfg['RABBITMQ_JUDGING_QUEUE']
    routing_key = cfg['RABBITMQ_DIAGNOSTIC_ROUTING_KEY']
    with closing(connect(cfg, 'RABBITMQ_SUBMISSION_PUBLISHER')) as producer, \
            closing(connect(cfg, 'RABBITMQ_JUDGING_CONSUMER')) as consumer:
        message = token_hex(16).encode()
        publisher = producer.channel()
        publisher.confirm_delivery()
        publisher.basic_publish(exchange, routing_key, message, mandatory=True)
        reader = consumer.channel()
        for _ in range(100):
            method, _, payload = reader.basic_get(queue, auto_ack=False)
            if not method:
                raise RuntimeError('Missing probe message')
            reader.basic_ack(method.delivery_tag)
            if payload == message:
                break
        else:
            raise RuntimeError('Probe mismatch')
        print('OK AMQP publisher confirm, consume, ack')

        def publish(channel):
            channel.confirm_delivery()
            channel.basic_publish(exchange, routing_key, message, mandatory=True)

        denied(producer, lambda ch: ch.basic_get(queue), 'Submission read')
        denied(consumer, publish, 'Judging write')
        for connection in (producer, consumer):
            denied(connection, lambda ch: ch.queue_declare(queue, durable=True), 'configure')
